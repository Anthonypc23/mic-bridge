//! Protocolo mic-bridge v1. Veja `protocol/PROTOCOL.md` na raiz do repositório.

pub const MAGIC: [u8; 2] = *b"MB";
pub const VERSION: u8 = 1;
pub const HEADER_LEN: usize = 12;

pub const AUDIO_PORT: u16 = 50505;
pub const DISCOVERY_PORT: u16 = 50506;

/// Formato de amostra suportado: PCM 16-bit little-endian com sinal.
pub const FORMAT_PCM_S16LE: u8 = 0;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum PacketType {
    Audio = 0,
    Ping = 1,
    Pong = 2,
    Hello = 3,
    HelloAck = 4,
    Bye = 5,
    Discover = 6,
    DiscoverReply = 7,
}

impl PacketType {
    fn from_u8(v: u8) -> Option<Self> {
        Some(match v {
            0 => Self::Audio,
            1 => Self::Ping,
            2 => Self::Pong,
            3 => Self::Hello,
            4 => Self::HelloAck,
            5 => Self::Bye,
            6 => Self::Discover,
            7 => Self::DiscoverReply,
            _ => return None,
        })
    }
}

/// Resultado do HELLO_ACK.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum HelloResult {
    Ok = 0,
    IncompatibleVersion = 1,
    UnsupportedFormat = 2,
}

#[derive(Debug, Clone, Copy)]
pub struct Header {
    pub version: u8,
    pub kind: PacketType,
    pub seq: u32,
    pub timestamp: u32,
}

#[derive(Debug)]
pub struct Packet<'a> {
    pub header: Header,
    pub payload: &'a [u8],
}

/// Lê um pacote. Retorna `None` se não for um pacote mic-bridge válido.
pub fn parse(buf: &[u8]) -> Option<Packet<'_>> {
    if buf.len() < HEADER_LEN || buf[0..2] != MAGIC {
        return None;
    }
    let header = Header {
        version: buf[2],
        kind: PacketType::from_u8(buf[3])?,
        seq: u32::from_le_bytes(buf[4..8].try_into().ok()?),
        timestamp: u32::from_le_bytes(buf[8..12].try_into().ok()?),
    };
    Some(Packet { header, payload: &buf[HEADER_LEN..] })
}

pub fn encode(kind: PacketType, seq: u32, timestamp: u32, payload: &[u8]) -> Vec<u8> {
    let mut v = Vec::with_capacity(HEADER_LEN + payload.len());
    v.extend_from_slice(&MAGIC);
    v.push(VERSION);
    v.push(kind as u8);
    v.extend_from_slice(&seq.to_le_bytes());
    v.extend_from_slice(&timestamp.to_le_bytes());
    v.extend_from_slice(payload);
    v
}

/// Escreve uma string curta (u8 tamanho + bytes UTF-8, máx. 255 bytes).
pub fn push_short_str(out: &mut Vec<u8>, s: &str) {
    let mut bytes = s.as_bytes();
    if bytes.len() > 255 {
        let mut end = 255;
        while !s.is_char_boundary(end) {
            end -= 1;
        }
        bytes = &bytes[..end];
    }
    out.push(bytes.len() as u8);
    out.extend_from_slice(bytes);
}

pub fn read_short_str(buf: &[u8]) -> Option<(String, &[u8])> {
    let (&len, rest) = buf.split_first()?;
    let len = len as usize;
    if rest.len() < len {
        return None;
    }
    Some((String::from_utf8_lossy(&rest[..len]).into_owned(), &rest[len..]))
}

#[derive(Debug, Clone)]
pub struct Hello {
    pub sample_rate: u32,
    pub channels: u8,
    pub format: u8,
    pub device_name: String,
}

pub fn parse_hello(payload: &[u8]) -> Option<Hello> {
    if payload.len() < 6 {
        return None;
    }
    let sample_rate = u32::from_le_bytes(payload[0..4].try_into().ok()?);
    let channels = payload[4];
    let format = payload[5];
    let (device_name, _) = read_short_str(&payload[6..]).unwrap_or_default();
    Some(Hello { sample_rate, channels, format, device_name })
}

pub fn hello_ack(result: HelloResult, pc_name: &str) -> Vec<u8> {
    let mut p = vec![result as u8];
    push_short_str(&mut p, pc_name);
    encode(PacketType::HelloAck, 0, 0, &p)
}

pub fn discover_reply(pc_name: &str) -> Vec<u8> {
    let mut p = AUDIO_PORT.to_le_bytes().to_vec();
    push_short_str(&mut p, pc_name);
    encode(PacketType::DiscoverReply, 0, 0, &p)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip() {
        let mut payload = 48000u32.to_le_bytes().to_vec();
        payload.extend_from_slice(&[1, FORMAT_PCM_S16LE]);
        push_short_str(&mut payload, "Galaxy");
        let bytes = encode(PacketType::Hello, 7, 99, &payload);
        let p = parse(&bytes).unwrap();
        assert_eq!(p.header.kind, PacketType::Hello);
        assert_eq!(p.header.seq, 7);
        assert_eq!(p.header.timestamp, 99);
        let h = parse_hello(p.payload).unwrap();
        assert_eq!(h.sample_rate, 48000);
        assert_eq!(h.channels, 1);
        assert_eq!(h.device_name, "Galaxy");
    }

    #[test]
    fn rejects_garbage() {
        assert!(parse(b"hello world!").is_none());
        assert!(parse(b"MB").is_none());
    }
}
