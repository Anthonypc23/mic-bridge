//! "Celular falso" para testar o app de PC sem o Android.
//! Descobre o PC, faz HELLO, envia um tom de 440 Hz e responde aos pings.
//!
//!     cargo run --example fake_phone -- [segundos] [ip-do-pc]

#[path = "../src/protocol.rs"]
#[allow(dead_code)]
mod protocol;

use std::net::{Ipv4Addr, SocketAddr, UdpSocket};
use std::time::{Duration, Instant};

use protocol::PacketType;

fn main() -> std::io::Result<()> {
    let args: Vec<String> = std::env::args().collect();
    let secs: u64 = args.get(1).and_then(|s| s.parse().ok()).unwrap_or(5);

    let sock = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, 0))?;
    sock.set_broadcast(true)?;
    sock.set_read_timeout(Some(Duration::from_millis(300)))?;

    // 1. Descoberta (ou IP informado)
    let pc: SocketAddr = if let Some(ip) = args.get(2) {
        format!("{ip}:{}", protocol::AUDIO_PORT).parse().unwrap()
    } else {
        let discover = protocol::encode(PacketType::Discover, 0, 0, &[]);
        let mut found = None;
        let mut buf = [0u8; 512];
        for _ in 0..10 {
            for target in [Ipv4Addr::BROADCAST, Ipv4Addr::LOCALHOST] {
                let _ = sock.send_to(&discover, (target, protocol::DISCOVERY_PORT));
            }
            if let Ok((n, from)) = sock.recv_from(&mut buf) {
                if let Some(p) = protocol::parse(&buf[..n]) {
                    if p.header.kind == PacketType::DiscoverReply {
                        let port = u16::from_le_bytes([p.payload[0], p.payload[1]]);
                        let (name, _) = protocol::read_short_str(&p.payload[2..]).unwrap();
                        println!("PC encontrado: {name} em {}:{port}", from.ip());
                        found = Some(SocketAddr::new(from.ip(), port));
                        break;
                    }
                }
            }
        }
        found.expect("PC não encontrado")
    };

    // 2. HELLO
    let mut hello = 48_000u32.to_le_bytes().to_vec();
    hello.extend_from_slice(&[1, protocol::FORMAT_PCM_S16LE]);
    protocol::push_short_str(&mut hello, "Celular de teste");
    sock.send_to(&protocol::encode(PacketType::Hello, 0, 0, &hello), pc)?;
    let mut buf = [0u8; 512];
    loop {
        let (n, _) = sock.recv_from(&mut buf).expect("sem HELLO_ACK");
        // ignora respostas de descoberta atrasadas
        if let Some(ack) = protocol::parse(&buf[..n]).filter(|p| p.header.kind == PacketType::HelloAck) {
            println!("HELLO_ACK resultado = {}", ack.payload[0]);
            break;
        }
    }

    // 3. Áudio: pacotes de 10 ms (480 amostras) em tempo real
    sock.set_nonblocking(true)?;
    let start = Instant::now();
    let mut seq = 0u32;
    let mut phase = 0f32;
    let mut pings = 0;
    while start.elapsed() < Duration::from_secs(secs) {
        let mut payload = Vec::with_capacity(960);
        for _ in 0..480 {
            let s = (phase.sin() * 0.3 * 32767.0) as i16;
            payload.extend_from_slice(&s.to_le_bytes());
            phase = (phase + 2.0 * std::f32::consts::PI * 440.0 / 48_000.0) % (2.0 * std::f32::consts::PI);
        }
        sock.send_to(&protocol::encode(PacketType::Audio, seq, seq * 480, &payload), pc)?;
        seq = seq.wrapping_add(1);

        while let Ok((n, from)) = sock.recv_from(&mut buf) {
            if let Some(p) = protocol::parse(&buf[..n]) {
                if p.header.kind == PacketType::Ping {
                    pings += 1;
                    sock.send_to(&protocol::encode(PacketType::Pong, 0, p.header.timestamp, &[]), from)?;
                }
            }
        }
        // mantém o ritmo de tempo real
        let due = start + Duration::from_millis(seq as u64 * 10);
        if let Some(wait) = due.checked_duration_since(Instant::now()) {
            std::thread::sleep(wait);
        }
    }

    sock.send_to(&protocol::encode(PacketType::Bye, seq, 0, &[]), pc)?;
    println!("Enviados {seq} pacotes, respondidos {pings} pings. BYE enviado.");
    Ok(())
}
