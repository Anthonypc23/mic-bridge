# Usar pelo cabo USB

O modo USB não depende do Wi-Fi: é o mais estável e tem a menor latência.
O áudio passa pelo cabo usando o `adb reverse` (ferramenta do Android).

## Requisitos no PC
- O `adb` (Android platform-tools): baixe o [platform-tools](https://developer.android.com/tools/releases/platform-tools) e coloque a pasta no `PATH`.
- O app do PC encontra o `adb` sozinho e mantém o `adb reverse` ativo (a cada 5 s). O log mostra `adb encontrado …: modo USB habilitado`.

## Ativar a depuração USB
1. **Configurações → Sobre o telefone → Informações do software**.
2. Toque **7 vezes** em **Número de compilação** até aparecer "Você agora é um desenvolvedor".
3. Volte para **Configurações → Opções do desenvolvedor** e ative **Depuração USB**.
4. Ligue o cabo no PC. No celular, aparece **"Permitir depuração USB?"**: marque **"Sempre permitir deste computador"** e toque em **Permitir**.

> O nome dos menus muda um pouco entre marcas (Samsung, Motorola, Xiaomi…), mas o caminho é parecido.

## Usar
1. No app do celular, em **Conexão**, escolha **USB** (ou deixe em **Automático**).
2. Toque em **Conectar**. O status mostra **"Conectado … · USB"**.

## Se não conectar pelo USB
- Desligue e ligue o cabo; confira se apareceu o aviso de permitir depuração no celular.
- Alguns cabos só carregam (não transmitem dados): teste outro cabo.
- No PC, rode `adb devices`: o celular deve aparecer como `device` (e não `unauthorized`).
- Deixe o celular no modo USB **"Transferência de arquivos"** se o modo "Só carregar" não funcionar.
