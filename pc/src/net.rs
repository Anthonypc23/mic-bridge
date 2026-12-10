//! Rede: recebe o áudio do celular por UDP (Wi-Fi) ou TCP (USB via `adb reverse`),
//! responde à descoberta automática e mantém a sessão viva com ping/pong.

use std::io::{Read, Write};
use std::net::{Ipv4Addr, SocketAddr, TcpListener, TcpStream, UdpSocket};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::mpsc::Sender;
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};

use anyhow::{Context, Result};

use crate::audio::{JITTER_MAX_MS, JITTER_TARGET_MS, Shared};
use crate::protocol::{self, HelloResult, PacketType};

/// Sem nenhum pacote por esse tempo, a conexão é considerada perdida.
const PEER_TIMEOUT: Duration = Duration::from_secs(3);
const PING_INTERVAL: Duration = Duration::from_secs(1);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Transport {
    Wifi,
    Usb,
}

#[derive(Debug, Clone)]
pub enum NetEvent {
    Connected { device: String, transport: Transport, addr: String },
    /// `lost = true`: caiu sem aviso (vamos aguardar a reconexão).
    Disconnected { lost: bool },
    Rtt(u32),
    Rejected(String),
}

#[derive(Clone)]
enum Peer {
    Udp(SocketAddr),
    Tcp { id: u64, stream: Arc<Mutex<TcpStream>> },
}

impl Peer {
    fn same(&self, other: &Peer) -> bool {
        match (self, other) {
            (Peer::Udp(a), Peer::Udp(b)) => a == b,
            (Peer::Tcp { id: a, .. }, Peer::Tcp { id: b, .. }) => a == b,
            _ => false,
        }
    }
}

struct Session {
    peer: Option<Peer>,
    last_rx: Instant,
    last_ping: Instant,
    expected_seq: Option<u32>,
    channels: u8,
    received: u64,
    lost: u64,
}

impl Session {
    fn summary(&self, shared: &Shared) -> String {
        let underruns = shared.jitter.lock().map(|j| j.underruns).unwrap_or(0);
        format!("pacotes recebidos: {}, perdidos: {}, buffer vazio: {}x", self.received, self.lost, underruns)
    }
}

pub struct Net {
    udp: UdpSocket,
    session: Mutex<Session>,
    shared: Arc<Shared>,
    events: Sender<NetEvent>,
    wake: Box<dyn Fn() + Send + Sync>,
    started: Instant,
    pc_name: String,
}

impl Net {
    fn now_ms(&self) -> u32 {
        self.started.elapsed().as_millis() as u32
    }

    fn emit(&self, ev: NetEvent) {
        let _ = self.events.send(ev);
        (self.wake)();
    }

    fn send(&self, peer: &Peer, bytes: &[u8]) {
        match peer {
            Peer::Udp(addr) => {
                let _ = self.udp.send_to(bytes, addr);
            }
            Peer::Tcp { stream, .. } => {
                if let Ok(mut s) = stream.lock() {
                    let len = (bytes.len() as u16).to_le_bytes();
                    let _ = s.write_all(&len).and_then(|_| s.write_all(bytes));
                }
            }
        }
    }

    fn handle(&self, buf: &[u8], from: Peer) {
        let Some(pkt) = protocol::parse(buf) else { return };
        let mut s = self.session.lock().unwrap();
        let is_current = s.peer.as_ref().is_some_and(|p| p.same(&from));

        match pkt.header.kind {
            PacketType::Hello => {
                if pkt.header.version != protocol::VERSION {
                    self.send(&from, &protocol::hello_ack(HelloResult::IncompatibleVersion, &self.pc_name));
                    let msg = format!("versão do celular (v{}) diferente da do PC (v{})", pkt.header.version, protocol::VERSION);
                    log::warn!("Conexão recusada: {msg}");
                    drop(s);
                    self.emit(NetEvent::Rejected(msg));
                    return;
                }
                let Some(hello) = protocol::parse_hello(pkt.payload) else { return };
                if hello.format != protocol::FORMAT_PCM_S16LE
                    || !(1..=2).contains(&hello.channels)
                    || !(8_000..=192_000).contains(&hello.sample_rate)
                {
                    self.send(&from, &protocol::hello_ack(HelloResult::UnsupportedFormat, &self.pc_name));
                    log::warn!("Formato não suportado: {hello:?}");
                    return;
                }
                self.send(&from, &protocol::hello_ack(HelloResult::Ok, &self.pc_name));
                if is_current {
                    return; // HELLO repetido do mesmo celular
                }
                log::info!("Celular conectado: {hello:?}");
                self.shared.input_rate.store(hello.sample_rate, Ordering::Relaxed);
                self.shared.jitter.lock().unwrap().reset(hello.sample_rate, JITTER_TARGET_MS, JITTER_MAX_MS);
                let (transport, addr) = match &from {
                    Peer::Udp(a) => (Transport::Wifi, a.ip().to_string()),
                    Peer::Tcp { .. } => (Transport::Usb, "USB".to_string()),
                };
                s.peer = Some(from);
                s.last_rx = Instant::now();
                s.expected_seq = None;
                s.channels = hello.channels;
                s.received = 0;
                s.lost = 0;
                drop(s);
                self.emit(NetEvent::Connected { device: hello.device_name, transport, addr });
            }
            PacketType::Audio if is_current => {
                s.last_rx = Instant::now();
                let ch = s.channels.max(1) as usize;
                let seq = pkt.header.seq;
                let frames = pkt.payload.len() / 2 / ch;
                let mut missing = 0usize;
                if let Some(exp) = s.expected_seq {
                    let diff = seq.wrapping_sub(exp) as i32;
                    if diff < 0 {
                        return; // atrasado ou duplicado: descarta
                    }
                    if diff > 0 {
                        s.lost += diff as u64;
                        if diff <= 50 {
                            missing = diff as usize * frames;
                        }
                    }
                }
                s.received += 1;
                s.expected_seq = Some(seq.wrapping_add(1));
                drop(s);

                let samples = pkt.payload.chunks_exact(2 * ch).map(|f| {
                    let sum: f32 = f
                        .chunks_exact(2)
                        .map(|b| i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0)
                        .sum();
                    sum / ch as f32
                });
                let mut j = self.shared.jitter.lock().unwrap();
                if missing > 0 {
                    j.push_silence(missing);
                }
                j.push(samples);
            }
            PacketType::Pong if is_current => {
                s.last_rx = Instant::now();
                let rtt = self.now_ms().wrapping_sub(pkt.header.timestamp);
                drop(s);
                if rtt < 10_000 {
                    self.emit(NetEvent::Rtt(rtt));
                }
            }
            PacketType::Ping if is_current => {
                s.last_rx = Instant::now();
                self.send(&from, &protocol::encode(PacketType::Pong, 0, pkt.header.timestamp, &[]));
            }
            PacketType::Bye if is_current => {
                log::info!("Celular desconectou (BYE) — {}", s.summary(&self.shared));
                s.peer = None;
                drop(s);
                self.emit(NetEvent::Disconnected { lost: false });
            }
            _ => {}
        }
    }

    /// Chamado periodicamente: envia pings e detecta queda.
    fn tick(&self) {
        let mut s = self.session.lock().unwrap();
        let Some(peer) = s.peer.clone() else { return };
        if s.last_rx.elapsed() > PEER_TIMEOUT {
            log::warn!("Sem pacotes há {:?}: conexão perdida — {}", PEER_TIMEOUT, s.summary(&self.shared));
            s.peer = None;
            drop(s);
            self.emit(NetEvent::Disconnected { lost: true });
            return;
        }
        if s.last_ping.elapsed() >= PING_INTERVAL {
            s.last_ping = Instant::now();
            drop(s);
            self.send(&peer, &protocol::encode(PacketType::Ping, 0, self.now_ms(), &[]));
        }
    }

    fn tcp_closed(&self, id: u64) {
        let mut s = self.session.lock().unwrap();
        if matches!(&s.peer, Some(Peer::Tcp { id: cur, .. }) if *cur == id) {
            log::info!("Conexão USB encerrada — {}", s.summary(&self.shared));
            s.peer = None;
            drop(s);
            self.emit(NetEvent::Disconnected { lost: true });
        }
    }
}

/// Inicia todas as threads de rede.
pub fn start(shared: Arc<Shared>, events: Sender<NetEvent>, wake: impl Fn() + Send + Sync + 'static) -> Result<()> {
    let udp = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, protocol::AUDIO_PORT))
        .with_context(|| format!("porta UDP {} ocupada (o mic-bridge já está aberto?)", protocol::AUDIO_PORT))?;
    udp.set_read_timeout(Some(Duration::from_millis(500)))?;
    let pc_name = std::env::var("COMPUTERNAME").unwrap_or_else(|_| "PC".into());

    let net = Arc::new(Net {
        udp,
        session: Mutex::new(Session {
            peer: None,
            last_rx: Instant::now(),
            last_ping: Instant::now(),
            expected_seq: None,
            channels: 1,
            received: 0,
            lost: 0,
        }),
        shared,
        events,
        wake: Box::new(wake),
        started: Instant::now(),
        pc_name,
    });

    // UDP (Wi-Fi)
    {
        let net = net.clone();
        thread::Builder::new().name("udp".into()).spawn(move || {
            let mut buf = [0u8; 4096];
            loop {
                match net.udp.recv_from(&mut buf) {
                    Ok((n, from)) => net.handle(&buf[..n], Peer::Udp(from)),
                    Err(e) if matches!(e.kind(), std::io::ErrorKind::WouldBlock | std::io::ErrorKind::TimedOut) => {}
                    // No Windows, um ICMP "porta inalcançável" aparece como erro no próximo recv: ignorar.
                    Err(e) => log::debug!("recv UDP: {e}"),
                }
            }
        })?;
    }

    // Descoberta: o celular manda DISCOVER em broadcast, respondemos direto pra ele.
    {
        let pc_name = net.pc_name.clone();
        let sock = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, protocol::DISCOVERY_PORT))
            .with_context(|| format!("porta UDP {} ocupada", protocol::DISCOVERY_PORT))?;
        thread::Builder::new().name("discovery".into()).spawn(move || {
            let reply = protocol::discover_reply(&pc_name);
            let mut buf = [0u8; 512];
            loop {
                if let Ok((n, from)) = sock.recv_from(&mut buf) {
                    if protocol::parse(&buf[..n]).is_some_and(|p| p.header.kind == PacketType::Discover) {
                        log::debug!("DISCOVER de {from}");
                        let _ = sock.send_to(&reply, from);
                    }
                }
            }
        })?;
    }

    // TCP (USB via `adb reverse tcp:50505 tcp:50505`): só aceita conexões locais.
    {
        let net = net.clone();
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, protocol::AUDIO_PORT))
            .with_context(|| format!("porta TCP {} ocupada", protocol::AUDIO_PORT))?;
        thread::Builder::new().name("tcp".into()).spawn(move || {
            static NEXT_ID: AtomicU64 = AtomicU64::new(1);
            for conn in listener.incoming().flatten() {
                let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
                let net = net.clone();
                let _ = thread::Builder::new().name(format!("tcp-{id}")).spawn(move || {
                    let _ = conn.set_nodelay(true);
                    let Ok(writer) = conn.try_clone() else { return };
                    let writer = Arc::new(Mutex::new(writer));
                    let mut reader = conn;
                    let mut len_buf = [0u8; 2];
                    let mut buf = vec![0u8; 65536];
                    loop {
                        if reader.read_exact(&mut len_buf).is_err() {
                            break;
                        }
                        let len = u16::from_le_bytes(len_buf) as usize;
                        if reader.read_exact(&mut buf[..len]).is_err() {
                            break;
                        }
                        net.handle(&buf[..len], Peer::Tcp { id, stream: writer.clone() });
                    }
                    net.tcp_closed(id);
                });
            }
        })?;
    }

    // Ping e detecção de queda
    {
        let net = net.clone();
        thread::Builder::new().name("ticker".into()).spawn(move || {
            loop {
                thread::sleep(Duration::from_millis(250));
                net.tick();
            }
        })?;
    }

    // Modo USB: mantém o `adb reverse` ativo se o adb estiver instalado.
    if let Some(adb) = find_adb() {
        log::info!("adb encontrado em {}: modo USB habilitado", adb.display());
        thread::Builder::new().name("adb".into()).spawn(move || {
            loop {
                run_hidden(&adb, &["reverse", "tcp:50505", "tcp:50505"]);
                thread::sleep(Duration::from_secs(5));
            }
        })?;
    } else {
        log::info!("adb não encontrado: modo USB desabilitado");
    }

    Ok(())
}

fn find_adb() -> Option<std::path::PathBuf> {
    if let Ok(home) = std::env::var("ANDROID_HOME") {
        let p = std::path::Path::new(&home).join("platform-tools").join("adb.exe");
        if p.exists() {
            return Some(p);
        }
    }
    let in_path = std::env::var_os("PATH").and_then(|paths| {
        std::env::split_paths(&paths).map(|d| d.join("adb.exe")).find(|p| p.exists())
    });
    in_path.or_else(|| {
        // Locais comuns: SDK do Android Studio e a pasta de ferramentas deste projeto.
        [dirs::data_local_dir().map(|d| d.join(r"Android\Sdk\platform-tools\adb.exe")),
         dirs::home_dir().map(|d| d.join(r"dev-tools\android-sdk\platform-tools\adb.exe"))]
            .into_iter()
            .flatten()
            .find(|p| p.exists())
    })
}

fn run_hidden(exe: &std::path::Path, args: &[&str]) {
    use std::os::windows::process::CommandExt;
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    let _ = std::process::Command::new(exe)
        .args(args)
        .creation_flags(CREATE_NO_WINDOW)
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .status();
}
