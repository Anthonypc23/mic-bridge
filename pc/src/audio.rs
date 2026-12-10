//! Saída de áudio: toca o que chega do celular num dispositivo do Windows
//! (por padrão o "CABLE Input" do VB-Audio Virtual Cable).

use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Arc, Mutex};

use anyhow::{Context, Result, anyhow};
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{FromSample, SampleFormat, SizedSample};

use crate::jitter::JitterBuffer;

pub const JITTER_TARGET_MS: u32 = 40;
pub const JITTER_MAX_MS: u32 = 200;

/// Estado compartilhado entre a rede (produtor) e a placa de som (consumidor).
pub struct Shared {
    pub jitter: Mutex<JitterBuffer>,
    /// Taxa de amostragem do áudio que vem do celular.
    pub input_rate: AtomicU32,
    pub gain_percent: AtomicU32,
    pub muted: AtomicBool,
    /// Sinaliza que o dispositivo de saída caiu e o stream precisa ser recriado.
    pub stream_failed: AtomicBool,
}

impl Shared {
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            jitter: Mutex::new(JitterBuffer::new(48_000, JITTER_TARGET_MS, JITTER_MAX_MS)),
            input_rate: AtomicU32::new(48_000),
            gain_percent: AtomicU32::new(100),
            muted: AtomicBool::new(false),
            stream_failed: AtomicBool::new(false),
        })
    }
}

/// Nomes amigáveis dos dispositivos de saída disponíveis.
pub fn list_output_devices() -> Vec<String> {
    let host = cpal::default_host();
    let Ok(devices) = host.output_devices() else { return vec![] };
    devices.filter_map(|d| d.description().ok().map(|desc| desc.name().to_string())).collect()
}

/// Escolhe o dispositivo: o configurado, senão o primeiro "CABLE Input".
pub fn pick_device_name(configured: Option<&str>, available: &[String]) -> Option<String> {
    if let Some(name) = configured {
        if available.iter().any(|d| d == name) {
            return Some(name.to_string());
        }
    }
    available.iter().find(|d| d.to_lowercase().contains("cable input")).cloned()
}

pub struct Output {
    stream: Option<cpal::Stream>,
    pub device_name: Option<String>,
}

impl Output {
    pub fn new() -> Self {
        Self { stream: None, device_name: None }
    }

    pub fn stop(&mut self) {
        self.stream = None;
        self.device_name = None;
    }

    pub fn start(&mut self, name: &str, shared: Arc<Shared>, on_error: impl Fn() + Send + 'static) -> Result<()> {
        self.stop();
        let host = cpal::default_host();
        let device = host
            .output_devices()?
            .find(|d| d.description().map(|desc| desc.name() == name).unwrap_or(false))
            .ok_or_else(|| anyhow!("dispositivo não encontrado: {name}"))?;
        let config = device.default_output_config().context("config padrão do dispositivo")?;
        log::info!("Saída: {name} — {config:?}");

        let format = config.sample_format();
        let config: cpal::StreamConfig = config.into();
        let stream = match format {
            SampleFormat::F32 => build::<f32>(&device, &config, shared, on_error)?,
            SampleFormat::I16 => build::<i16>(&device, &config, shared, on_error)?,
            SampleFormat::I32 => build::<i32>(&device, &config, shared, on_error)?,
            SampleFormat::U16 => build::<u16>(&device, &config, shared, on_error)?,
            other => return Err(anyhow!("formato de amostra não suportado: {other}")),
        };
        stream.play()?;
        self.stream = Some(stream);
        self.device_name = Some(name.to_string());
        Ok(())
    }
}

fn build<T>(
    device: &cpal::Device,
    config: &cpal::StreamConfig,
    shared: Arc<Shared>,
    on_error: impl Fn() + Send + 'static,
) -> Result<cpal::Stream>
where
    T: SizedSample + FromSample<f32>,
{
    let channels = config.channels as usize;
    let out_rate = config.sample_rate as f64;

    // Reamostrador linear: `a` e `b` são as amostras vizinhas, `frac` a posição entre elas.
    let mut a = 0.0f32;
    let mut b = 0.0f32;
    let mut frac = 0.0f64;

    let data_fn = move |data: &mut [T], _: &cpal::OutputCallbackInfo| {
        let in_rate = shared.input_rate.load(Ordering::Relaxed) as f64;
        let gain = if shared.muted.load(Ordering::Relaxed) {
            0.0
        } else {
            shared.gain_percent.load(Ordering::Relaxed) as f32 / 100.0
        };
        let Ok(mut jitter) = shared.jitter.lock() else { return };
        let step = in_rate / out_rate * jitter.drift_factor();

        for frame in data.chunks_mut(channels) {
            let s = a + (b - a) * frac as f32;
            let v = T::from_sample((s * gain).clamp(-1.0, 1.0));
            for out in frame.iter_mut() {
                *out = v;
            }
            frac += step;
            while frac >= 1.0 {
                frac -= 1.0;
                a = b;
                b = jitter.pop();
            }
        }
    };

    let err_fn = move |err: cpal::Error| {
        use cpal::ErrorKind::*;
        match err.kind() {
            // Falhas leves (ex.: uma amostra atrasada) não derrubam o stream.
            RealtimeDenied | ResourceExhausted => log::debug!("Aviso no stream de saída: {err}"),
            _ => {
                log::warn!("Erro no stream de saída: {err}");
                on_error();
            }
        }
    };

    Ok(device.build_output_stream(config.clone(), data_fn, err_fn, None)?)
}
