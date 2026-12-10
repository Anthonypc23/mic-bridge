//! Gera `assets/mic-bridge.ico` (ícone do .exe) a partir do mesmo desenho da bandeja.
//!
//!     cargo run --example gen_ico

#[path = "../src/icon.rs"]
#[allow(dead_code)]
mod icon;

fn main() -> std::io::Result<()> {
    let sizes = [16u32, 24, 32, 48, 64, 128, 256];
    let images: Vec<Vec<u8>> = sizes.iter().map(|&s| bmp_entry(&icon::rgba(icon::Status::Connected, false, s), s)).collect();

    let mut ico = Vec::new();
    ico.extend_from_slice(&[0, 0, 1, 0]);
    ico.extend_from_slice(&(sizes.len() as u16).to_le_bytes());
    let mut offset = 6 + 16 * sizes.len() as u32;
    for (s, img) in sizes.iter().zip(&images) {
        let d = if *s >= 256 { 0 } else { *s as u8 };
        ico.extend_from_slice(&[d, d, 0, 0, 1, 0, 32, 0]);
        ico.extend_from_slice(&(img.len() as u32).to_le_bytes());
        ico.extend_from_slice(&offset.to_le_bytes());
        offset += img.len() as u32;
    }
    for img in &images {
        ico.extend_from_slice(img);
    }
    std::fs::write("assets/mic-bridge.ico", ico)?;
    println!("assets/mic-bridge.ico gerado");
    Ok(())
}

/// Imagem do ICO no formato BMP 32 bits (BGRA, de baixo para cima) + máscara AND.
fn bmp_entry(rgba: &[u8], size: u32) -> Vec<u8> {
    let mut v = Vec::new();
    v.extend_from_slice(&40u32.to_le_bytes());
    v.extend_from_slice(&(size as i32).to_le_bytes());
    v.extend_from_slice(&((size * 2) as i32).to_le_bytes());
    v.extend_from_slice(&1u16.to_le_bytes());
    v.extend_from_slice(&32u16.to_le_bytes());
    v.extend_from_slice(&[0u8; 24]);
    for y in (0..size).rev() {
        for x in 0..size {
            let i = ((y * size + x) * 4) as usize;
            v.extend_from_slice(&[rgba[i + 2], rgba[i + 1], rgba[i], rgba[i + 3]]);
        }
    }
    let row = size.div_ceil(32) * 4;
    v.extend(std::iter::repeat_n(0u8, (row * size) as usize));
    v
}
