#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

//! mic-bridge (PC): ícone na bandeja que recebe o microfone do celular
//! e toca num microfone virtual do Windows (VB-Audio Virtual Cable).

mod audio;
mod config;
mod icon;
mod jitter;
mod net;
mod protocol;

use std::sync::Arc;
use std::sync::atomic::Ordering;
use std::sync::mpsc::{self, Receiver};
use std::time::{Duration, Instant};

use anyhow::Result;
use tray_icon::menu::{CheckMenuItem, Menu, MenuEvent, MenuItem, PredefinedMenuItem, Submenu};
use tray_icon::{MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};
use windows_sys::Win32::Foundation::{ERROR_ALREADY_EXISTS, GetLastError};
use windows_sys::Win32::System::Threading::{CreateMutexW, GetCurrentThreadId};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    DispatchMessageW, GetMessageW, MSG, PostThreadMessageW, SetTimer, TranslateMessage, WM_APP, WM_TIMER,
};

use audio::{Output, Shared};
use config::{Config, autostart};
use icon::Status;
use net::{NetEvent, Transport};

const VOLUMES: [u32; 5] = [50, 75, 100, 150, 200];
/// Depois de perder a conexão, por quanto tempo mostramos "Reconectando".
const RECONNECT_GRACE: Duration = Duration::from_secs(15);

enum NetState {
    Waiting,
    Connected { device: String, transport: Transport, addr: String },
    Reconnecting(Instant),
}

struct App {
    cfg: Config,
    shared: Arc<Shared>,
    output: Output,
    net_rx: Receiver<NetEvent>,

    net: NetState,
    rtt: Option<u32>,
    audio_error: Option<String>,
    rejected: Option<String>,
    last_audio_retry: Instant,

    tray: TrayIcon,
    last_icon: Option<(Status, bool)>,
    status_item: MenuItem,
    mute_item: CheckMenuItem,
    device_menu: Submenu,
    device_items: Vec<(CheckMenuItem, String)>,
    refresh_item: MenuItem,
    volume_items: Vec<(CheckMenuItem, u32)>,
    autostart_item: CheckMenuItem,
    logs_item: MenuItem,
    quit_item: MenuItem,
    quit: bool,
}

fn main() {
    if !single_instance() {
        return;
    }
    init_logging();
    log::info!("mic-bridge {} iniciando", env!("CARGO_PKG_VERSION"));
    if let Err(e) = run() {
        log::error!("Erro fatal: {e:?}");
        notify(&format!("Erro ao iniciar: {e}"));
    }
}

fn run() -> Result<()> {
    let cfg = Config::load();
    let shared = Shared::new();
    shared.gain_percent.store(cfg.gain_percent, Ordering::Relaxed);
    shared.muted.store(cfg.muted, Ordering::Relaxed);

    let main_thread = unsafe { GetCurrentThreadId() };
    let wake = move || unsafe {
        PostThreadMessageW(main_thread, WM_APP, 0, 0);
    };

    let (tx, net_rx) = mpsc::channel();
    net::start(shared.clone(), tx, wake)?;

    // ----- Menu -----
    let menu = Menu::new();
    let status_item = MenuItem::new("Aguardando o celular…", false, None);
    let mute_item = CheckMenuItem::new("Mudo", true, cfg.muted, None);
    let device_menu = Submenu::new("Dispositivo de saída", true);
    let refresh_item = MenuItem::new("Atualizar lista", true, None);
    let volume_menu = Submenu::new("Volume", true);
    let volume_items: Vec<_> = VOLUMES
        .iter()
        .map(|&v| (CheckMenuItem::new(format!("{v}%"), true, v == cfg.gain_percent, None), v))
        .collect();
    for (item, _) in &volume_items {
        volume_menu.append(item)?;
    }
    let autostart_item = CheckMenuItem::new("Iniciar com o Windows", true, autostart::is_enabled(), None);
    let logs_item = MenuItem::new("Abrir pasta de logs", true, None);
    let quit_item = MenuItem::new("Sair", true, None);

    menu.append_items(&[
        &status_item,
        &PredefinedMenuItem::separator(),
        &mute_item,
        &device_menu,
        &volume_menu,
        &PredefinedMenuItem::separator(),
        &autostart_item,
        &logs_item,
        &PredefinedMenuItem::separator(),
        &quit_item,
    ])?;

    let tray = TrayIconBuilder::new()
        .with_menu(Box::new(menu))
        .with_menu_on_left_click(false)
        .with_tooltip("mic-bridge")
        .with_icon(icon::make(Status::Waiting, cfg.muted))
        .build()?;

    let mut app = App {
        cfg,
        shared,
        output: Output::new(),
        net_rx,
        net: NetState::Waiting,
        rtt: None,
        audio_error: None,
        rejected: None,
        last_audio_retry: Instant::now(),
        tray,
        last_icon: None,
        status_item,
        mute_item,
        device_menu,
        device_items: vec![],
        refresh_item,
        volume_items,
        autostart_item,
        logs_item,
        quit_item,
        quit: false,
    };
    app.rebuild_device_menu();
    app.open_output(true);
    app.update_ui();

    unsafe { SetTimer(std::ptr::null_mut(), 0, 1000, None) };

    let mut msg: MSG = unsafe { std::mem::zeroed() };
    while !app.quit {
        let r = unsafe { GetMessageW(&mut msg, std::ptr::null_mut(), 0, 0) };
        if r <= 0 {
            break;
        }
        unsafe {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
        if msg.message == WM_TIMER {
            app.on_timer();
        }
        app.process_events();
    }

    log::info!("Encerrando");
    app.output.stop();
    Ok(())
}

impl App {
    fn process_events(&mut self) {
        while let Ok(ev) = self.net_rx.try_recv() {
            self.on_net(ev);
        }
        while let Ok(ev) = TrayIconEvent::receiver().try_recv() {
            if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = ev {
                self.set_muted(!self.cfg.muted);
            }
        }
        while let Ok(ev) = MenuEvent::receiver().try_recv() {
            self.on_menu(ev);
        }
        self.update_ui();
    }

    fn on_net(&mut self, ev: NetEvent) {
        match ev {
            NetEvent::Connected { device, transport, addr } => {
                let how = if transport == Transport::Usb { "USB" } else { "Wi-Fi" };
                notify(&format!("Celular conectado: {device} ({how})"));
                self.rejected = None;
                self.rtt = None;
                self.net = NetState::Connected { device, transport, addr };
            }
            NetEvent::Disconnected { lost } => {
                self.rtt = None;
                if lost {
                    notify("Conexão perdida, aguardando reconexão…");
                    self.net = NetState::Reconnecting(Instant::now());
                } else {
                    self.net = NetState::Waiting;
                }
            }
            NetEvent::Rtt(ms) => self.rtt = Some(ms),
            NetEvent::Rejected(msg) => {
                notify(&format!("Conexão recusada: {msg}. Atualize os dois apps."));
                self.rejected = Some(msg);
            }
        }
    }

    fn on_menu(&mut self, ev: MenuEvent) {
        let id = ev.id;
        if id == *self.mute_item.id() {
            self.set_muted(self.mute_item.is_checked());
        } else if id == *self.quit_item.id() {
            self.quit = true;
        } else if id == *self.logs_item.id() {
            let _ = std::process::Command::new("explorer.exe").arg(config::logs_dir()).spawn();
        } else if id == *self.autostart_item.id() {
            let want = self.autostart_item.is_checked();
            if let Err(e) = autostart::set(want) {
                log::warn!("Falha ao configurar início automático: {e}");
            }
            self.autostart_item.set_checked(autostart::is_enabled());
        } else if id == *self.refresh_item.id() {
            self.rebuild_device_menu();
        } else if let Some(&(_, v)) = self.volume_items.iter().find(|(i, _)| *i.id() == id) {
            self.cfg.gain_percent = v;
            self.shared.gain_percent.store(v, Ordering::Relaxed);
            self.cfg.save();
            for (item, iv) in &self.volume_items {
                item.set_checked(*iv == v);
            }
        } else if let Some((_, name)) = self.device_items.iter().find(|(i, _)| *i.id() == id) {
            self.cfg.device_name = Some(name.clone());
            self.cfg.save();
            self.open_output(true);
        }
    }

    fn on_timer(&mut self) {
        if let NetState::Reconnecting(since) = self.net {
            if since.elapsed() > RECONNECT_GRACE {
                self.net = NetState::Waiting;
            }
        }
        // Dispositivo caiu, ou ainda não existe (ex.: VB-Cable instalado depois): tenta de novo.
        let failed = self.shared.stream_failed.swap(false, Ordering::Relaxed);
        if failed || (self.audio_error.is_some() && self.last_audio_retry.elapsed() > Duration::from_secs(3)) {
            if failed {
                log::warn!("Dispositivo de saída caiu; reabrindo");
            }
            self.open_output(false);
            self.rebuild_device_menu();
        }
    }

    fn set_muted(&mut self, muted: bool) {
        self.cfg.muted = muted;
        self.shared.muted.store(muted, Ordering::Relaxed);
        self.mute_item.set_checked(muted);
        self.cfg.save();
    }

    fn open_output(&mut self, announce: bool) {
        self.last_audio_retry = Instant::now();
        let available = audio::list_output_devices();
        let Some(name) = audio::pick_device_name(self.cfg.device_name.as_deref(), &available) else {
            self.output.stop();
            if self.audio_error.is_none() || announce {
                notify("VB-Cable não encontrado. Instale o VB-Audio Virtual Cable ou escolha um dispositivo no menu.");
            }
            self.audio_error = Some("VB-Cable não encontrado".into());
            return;
        };
        let shared = self.shared.clone();
        let flag = self.shared.clone();
        match self.output.start(&name, shared, move || flag.stream_failed.store(true, Ordering::Relaxed)) {
            Ok(()) => {
                if self.audio_error.take().is_some() {
                    log::info!("Saída de áudio recuperada: {name}");
                }
            }
            Err(e) => {
                log::warn!("Falha ao abrir {name}: {e:?}");
                self.audio_error = Some(format!("Falha no dispositivo: {name}"));
            }
        }
    }

    fn rebuild_device_menu(&mut self) {
        self.device_items.clear();
        while self.device_menu.remove_at(0).is_some() {}
        let current = self.output.device_name.clone();
        for name in audio::list_output_devices() {
            let item = CheckMenuItem::new(&name, true, current.as_deref() == Some(name.as_str()), None);
            let _ = self.device_menu.append(&item);
            self.device_items.push((item, name));
        }
        let _ = self.device_menu.append(&PredefinedMenuItem::separator());
        let _ = self.device_menu.append(&self.refresh_item);
    }

    fn update_ui(&mut self) {
        let muted = self.cfg.muted;
        let (status, text) = if let Some(err) = self.audio_error.as_ref().or(self.rejected.as_ref()) {
            (Status::Error, format!("Erro: {err}"))
        } else {
            match &self.net {
                NetState::Waiting => (Status::Waiting, "Aguardando o celular…".to_string()),
                NetState::Reconnecting(_) => (Status::Reconnecting, "Reconectando…".to_string()),
                NetState::Connected { device, transport, addr } => {
                    let how = match transport {
                        Transport::Wifi => format!("Wi-Fi, {addr}"),
                        Transport::Usb => "USB".to_string(),
                    };
                    let rtt = self.rtt.map(|ms| format!(" · {ms} ms")).unwrap_or_default();
                    (Status::Connected, format!("Conectado: {device} ({how}){rtt}"))
                }
            }
        };
        let text = if muted { format!("{text} · MUDO") } else { text };

        if self.last_icon != Some((status, muted)) {
            let _ = self.tray.set_icon(Some(icon::make(status, muted)));
            self.last_icon = Some((status, muted));
        }
        let _ = self.tray.set_tooltip(Some(format!("mic-bridge — {text}")));
        self.status_item.set_text(&text);
    }
}

fn notify(body: &str) {
    log::info!("Notificação: {body}");
    let body = body.to_string();
    std::thread::spawn(move || {
        let _ = notify_rust::Notification::new().summary("mic-bridge").body(&body).show();
    });
}

fn single_instance() -> bool {
    let name: Vec<u16> = "Local\\mic-bridge-single-instance\0".encode_utf16().collect();
    unsafe {
        let handle = CreateMutexW(std::ptr::null(), 0, name.as_ptr());
        // O handle fica aberto até o processo terminar, de propósito.
        !handle.is_null() && GetLastError() != ERROR_ALREADY_EXISTS
    }
}

fn init_logging() {
    let dir = config::logs_dir();
    let _ = std::fs::create_dir_all(&dir);
    let path = dir.join("mic-bridge.log");
    // Recomeça o arquivo quando passa de 5 MB.
    if std::fs::metadata(&path).map(|m| m.len() > 5 * 1024 * 1024).unwrap_or(false) {
        let _ = std::fs::rename(&path, dir.join("mic-bridge.old.log"));
    }
    let file = std::fs::OpenOptions::new().create(true).append(true).open(&path);
    let cfg = simplelog::ConfigBuilder::new().set_time_offset_to_local().unwrap_or_else(|c| c).build();
    let mut loggers: Vec<Box<dyn simplelog::SharedLogger>> = vec![];
    if let Ok(f) = file {
        loggers.push(simplelog::WriteLogger::new(log::LevelFilter::Info, cfg.clone(), f));
    }
    #[cfg(debug_assertions)]
    loggers.push(simplelog::SimpleLogger::new(log::LevelFilter::Debug, cfg));
    let _ = simplelog::CombinedLogger::init(loggers);
}
