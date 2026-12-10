# Protocolo mic-bridge — v1

O celular captura o microfone e envia para o PC. O PC é o servidor.

## Transportes

| Modo | Transporte | Endereço |
|---|---|---|
| Wi-Fi | UDP | PC: `0.0.0.0:50505` |
| USB | TCP via `adb reverse tcp:50505 tcp:50505` | celular conecta em `127.0.0.1:50505` |
| Descoberta | UDP broadcast | PC: `0.0.0.0:50506` |

No **TCP**, cada pacote é precedido por um `u16` little-endian com o tamanho do pacote.
No **UDP**, cada datagrama é um pacote.

## Cabeçalho (12 bytes, little-endian)

| Offset | Campo | Tipo | Descrição |
|---|---|---|---|
| 0 | `magic` | `[u8; 2]` | `"MB"` (`0x4D 0x42`) |
| 2 | `version` | `u8` | Versão do protocolo (`1`) |
| 3 | `type` | `u8` | Tipo do pacote (tabela abaixo) |
| 4 | `seq` | `u32` | Número de sequência (áudio) |
| 8 | `timestamp` | `u32` | Áudio: contador de amostras. Ping/Pong: relógio em ms de quem enviou o Ping |

## Tipos de pacote

| Valor | Nome | Direção | Payload |
|---|---|---|---|
| 0 | `AUDIO` | celular → PC | Amostras PCM s16le intercaladas (recomendado: 10 ms = 480 amostras a 48 kHz) |
| 1 | `PING` | ambos | — (`timestamp` = relógio de quem envia, em ms) |
| 2 | `PONG` | ambos | — (`timestamp` copiado do PING) |
| 3 | `HELLO` | celular → PC | `u32 sample_rate`, `u8 channels`, `u8 format`, `str nome_do_aparelho` |
| 4 | `HELLO_ACK` | PC → celular | `u8 resultado`, `str nome_do_pc` |
| 5 | `BYE` | celular → PC | — |
| 6 | `DISCOVER` | celular → broadcast `:50506` | — |
| 7 | `DISCOVER_REPLY` | PC → celular | `u16 porta_de_audio`, `str nome_do_pc` |

`str` = `u8` com o tamanho + bytes UTF-8 (no máximo 255).

`format`: `0` = PCM 16-bit com sinal, little-endian. `channels`: 1 ou 2 (o PC mistura para mono).

`resultado` do HELLO_ACK: `0` = ok, `1` = versão incompatível, `2` = formato não suportado.

## Fluxo

```
Celular                                  PC
  │── DISCOVER (broadcast :50506) ──────►│
  │◄──────────── DISCOVER_REPLY ─────────│   (unicast, com a porta e o nome do PC)
  │── HELLO ────────────────────────────►│
  │◄──────────── HELLO_ACK (0 = ok) ─────│
  │── AUDIO, AUDIO, AUDIO… ─────────────►│   (a cada 10 ms)
  │◄──────────── PING (a cada 1 s) ──────│
  │── PONG ─────────────────────────────►│   (o PC calcula a latência)
  │── BYE ──────────────────────────────►│   (ao parar)
```

## Regras de robustez

- **PC:** sem nenhum pacote do celular por **3 s** → considera a conexão perdida e aguarda um novo HELLO.
- **Celular:** sem PING do PC por **3 s** → volta para a descoberta e reenvia HELLO (reconexão automática).
- **Celular:** sem resposta à descoberta → tenta novamente a cada 1 s (e tenta o último IP conhecido).
- **Sequência:** pacotes atrasados ou duplicados são descartados; lacunas de até 50 pacotes são preenchidas com silêncio.
- **Versões:** se `version` for diferente, o PC responde `HELLO_ACK` com resultado `1`, e os dois apps avisam o usuário em vez de cair sem explicação.
- Um HELLO de outro endereço substitui a sessão atual (ex.: o celular trocou de IP).
