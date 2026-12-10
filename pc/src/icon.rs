//! Ícone de microfone desenhado em código (sem arquivos de imagem), com a cor do status.

use tray_icon::Icon;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Status {
    Waiting,
    Connected,
    Reconnecting,
    Error,
}

impl Status {
    fn color(self) -> [u8; 3] {
        match self {
            Status::Waiting => [0x9E, 0x9E, 0x9E],      // cinza
            Status::Connected => [0x2E, 0xCC, 0x71],    // verde
            Status::Reconnecting => [0xF5, 0xB0, 0x41], // amarelo
            Status::Error => [0xE7, 0x4C, 0x3C],        // vermelho
        }
    }
}

const SIZE: u32 = 32;
const SS: u32 = 4; // supersampling por eixo (anti-aliasing)

fn dist_segment(px: f32, py: f32, ax: f32, ay: f32, bx: f32, by: f32) -> f32 {
    let (dx, dy) = (bx - ax, by - ay);
    let t = (((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)).clamp(0.0, 1.0);
    ((px - ax - t * dx).powi(2) + (py - ay - t * dy).powi(2)).sqrt()
}

/// Retorna (cobertura do microfone, cobertura do risco de mudo) no ponto.
fn shape(x: f32, y: f32, muted: bool) -> (bool, bool, bool) {
    // Cápsula do microfone: segmento vertical com raio 5,5
    let capsule = dist_segment(x, y, 16.0, 8.5, 16.0, 14.5) <= 5.5;
    // Arco em "U" em volta da cápsula (metade de baixo de um anel)
    let r = ((x - 16.0).powi(2) + (y - 14.5).powi(2)).sqrt();
    let arc = y >= 14.5 && (8.5..=10.8).contains(&r);
    // Haste e base
    let stem = (15.0..=17.0).contains(&x) && (24.5..=28.0).contains(&y);
    let base = (10.5..=21.5).contains(&x) && (27.0..=29.0).contains(&y);
    let mic = capsule || arc || stem || base;

    if !muted {
        return (mic, false, false);
    }
    let d = dist_segment(x, y, 5.0, 4.0, 27.0, 28.0);
    (mic, d <= 1.8, d <= 3.6)
}

pub fn make(status: Status, muted: bool) -> Icon {
    Icon::from_rgba(rgba(status, muted, SIZE), SIZE, SIZE).expect("ícone válido")
}

/// Desenha o ícone em qualquer tamanho (a geometria é definida numa grade de 32×32).
pub fn rgba(status: Status, muted: bool, size: u32) -> Vec<u8> {
    let [r, g, b] = if muted { [0x9E, 0x9E, 0x9E] } else { status.color() };
    let mut rgba = Vec::with_capacity((size * size * 4) as usize);
    let n = (SS * SS) as f32;
    let scale = SIZE as f32 / size as f32;
    for py in 0..size {
        for px in 0..size {
            let (mut mic, mut slash, mut halo) = (0.0, 0.0, 0.0);
            for sy in 0..SS {
                for sx in 0..SS {
                    let x = (px as f32 + (sx as f32 + 0.5) / SS as f32) * scale;
                    let y = (py as f32 + (sy as f32 + 0.5) / SS as f32) * scale;
                    let (m, s, h) = shape(x, y, muted);
                    mic += m as u8 as f32;
                    slash += s as u8 as f32;
                    halo += h as u8 as f32;
                }
            }
            let (mic, slash, halo) = (mic / n, slash / n, halo / n);
            // Em volta do risco, "apaga" o microfone para o risco ficar legível.
            let mic = mic * (1.0 - (halo - slash).max(0.0));
            let (pr, pg, pb, pa) = if slash > 0.0 {
                let a = slash.max(mic);
                let mix = slash / a.max(1e-6);
                (
                    lerp(r, 0xE7, mix),
                    lerp(g, 0x4C, mix),
                    lerp(b, 0x3C, mix),
                    a,
                )
            } else {
                (r, g, b, mic)
            };
            rgba.extend_from_slice(&[pr, pg, pb, (pa * 255.0).round() as u8]);
        }
    }
    rgba
}

fn lerp(a: u8, b: u8, t: f32) -> u8 {
    (a as f32 + (b as f32 - a as f32) * t.clamp(0.0, 1.0)).round() as u8
}
