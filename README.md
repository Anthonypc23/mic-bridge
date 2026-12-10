# mic-bridge

Use o **microfone do celular (Android)** como **microfone do PC (Windows)**, por Wi-Fi ou cabo USB.

Projeto pessoal, feito para substituir o AudioRelay com foco em **não cair a conexão**.

```
📱 Celular (app Android) ──Wi-Fi/USB──► 💻 PC (ícone na bandeja) ──► 🎤 "CABLE Output" (microfone no Discord, OBS, jogos…)
```

## Estrutura

| Pasta | Conteúdo |
|---|---|
| [`pc/`](pc) | App Windows em Rust: ícone na bandeja, recebe o áudio e toca no VB-Cable |
| [`android/`](android) | App Android em Kotlin *(em construção)* |
| [`protocol/`](protocol/PROTOCOL.md) | Especificação do protocolo de rede |
| [`docs/`](docs) | Guias de instalação e uso |

## Requisitos no PC

- Windows 10/11
- [VB-Audio Virtual Cable](https://vb-audio.com/Cable/) (gratuito): cria o microfone virtual
- Para o modo USB: `adb` (Android platform-tools) no `PATH` ou em `ANDROID_HOME`

## Uso

1. Instale o VB-Cable e o `mic-bridge.exe`.
2. Abra o app no celular e toque em **Conectar**: ele encontra o PC sozinho.
3. No programa que vai usar o microfone (Discord, OBS…), escolha **"CABLE Output (VB-Audio Virtual Cable)"**.

### Ícone na bandeja

| Cor | Status |
|---|---|
| ⚪ cinza | Aguardando o celular |
| 🟢 verde | Conectado |
| 🟡 amarelo | Reconectando |
| 🔴 vermelho | Erro (ex.: VB-Cable não encontrado) |
| riscado | Mudo |

- **Clique esquerdo:** liga ou desliga o mudo.
- **Clique direito:** menu (dispositivo de saída, volume, iniciar com o Windows, logs).
- Logs: `%LOCALAPPDATA%\mic-bridge\logs`

## Desenvolvimento (PC)

```sh
cd pc
cargo test
cargo run                                  # app na bandeja (debug, com console)
cargo run --example fake_phone -- 10       # celular falso: envia um tom de 440 Hz por 10 s
cargo build --release                      # gera target/release/mic-bridge.exe
```
