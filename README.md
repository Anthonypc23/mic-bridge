# mic-bridge

Use o **microfone do celular (Android)** como **microfone do PC (Windows)**, pelo Wi-Fi ou pelo cabo USB.

Projeto pessoal, feito para substituir o AudioRelay com foco em **não cair a conexão**.

```
📱 Celular (app Android) ──Wi-Fi ou USB──► 💻 PC (ícone na bandeja) ──► 🎤 "CABLE Output" (microfone no Discord, OBS, jogos…)
```

## Instalar

📦 Baixe a versão mais recente em **[Releases](https://github.com/Anthonypc23/mic-bridge/releases/latest)**:
- `mic-bridge-windows.zip` → extraia e dê duplo clique em **`Instalar.bat`**
- `mic-bridge.apk` → instale no celular

Passo a passo completo: **[docs/INSTALACAO.md](docs/INSTALACAO.md)** · Cabo USB: **[docs/USB.md](docs/USB.md)** · Problemas: **[docs/PROBLEMAS.md](docs/PROBLEMAS.md)**

## Como funciona

| Parte | Tecnologia | O que faz |
|---|---|---|
| [`android/`](android) | Kotlin + Jetpack Compose (Material 3) | Captura o microfone (48 kHz mono) num serviço em primeiro plano, com WakeLock e WifiLock para não ser suspenso com a tela apagada |
| [`pc/`](pc) | Rust (`cpal`/WASAPI + `tray-icon`) | Recebe o áudio, absorve a variação da rede (buffer de 40 ms com compensação de drift) e toca no **VB-Audio Virtual Cable** |
| [`protocol/`](protocol/PROTOCOL.md) | — | Protocolo próprio sobre UDP (Wi-Fi) e TCP (USB via `adb reverse`), com descoberta automática |

**Contra quedas:** descoberta automática (o IP do celular pode mudar), ping a cada 1 s, detecção de queda em 3 s e reconexão automática, aviso claro se as versões forem incompatíveis, e um modo USB que não depende do Wi-Fi.

### Ícone na bandeja do PC

| Cor | Status |
|---|---|
| ⚪ cinza | Aguardando o celular |
| 🟢 verde | Conectado |
| 🟡 amarelo | Reconectando |
| 🔴 vermelho | Erro (ex.: VB-Cable não encontrado) |
| riscado | Mudo |

**Clique esquerdo:** liga ou desliga o mudo. **Clique direito:** menu com dispositivo de saída, volume (50–200%), iniciar com o Windows, logs e sair.

## Desenvolvimento

**PC** (Rust estável, Windows):
```sh
cd pc
cargo test
cargo run                                  # app na bandeja (debug, com console)
cargo run --example fake_phone -- 10       # "celular falso": envia um tom de 440 Hz por 10 s
cargo run --example gen_ico                # regenera assets/mic-bridge.ico
cargo build --release                      # target/release/mic-bridge.exe (~1 MB)
```

**Android** (JDK 17 + Android SDK, plataforma 37.1):
```sh
cd android
./gradlew assembleRelease                  # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest                # testes do protocolo
# Testes de integração contra o app do PC rodando nesta máquina (Wi-Fi/UDP e USB/TCP):
MICBRIDGE_PC_TEST=1 ./gradlew testDebugUnitTest
```

**Scripts** ([`scripts/`](scripts)): `Instalar.bat`, `Desinstalar.bat`, `Instalar no celular (USB).bat`.
