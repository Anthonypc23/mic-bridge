# Instalação

São dois apps: o do **PC** (ícone na bandeja) e o do **celular** (Android).

## 1. PC (Windows 10/11)

1. Baixe o `mic-bridge-windows.zip` em [Releases](https://github.com/Anthonypc23/mic-bridge/releases/latest) e extraia (ou use a pasta `release/` local).
2. Dê **duplo clique em `Instalar.bat`** e clique em **Sim** no aviso de administrador.
   O instalador:
   - copia o app para `%LOCALAPPDATA%\Programs\mic-bridge`
   - libera o app no Firewall do Windows (UDP 50505/50506)
   - ativa o início automático com o Windows e cria o atalho no Menu Iniciar
   - **instala o VB-Audio Virtual Cable** se ainda não estiver instalado (clique em **Install Driver**)
   - abre o app: aparece um **ícone de microfone perto do relógio** (pode estar escondido na setinha `^`)
3. Se o VB-Cable foi instalado agora, **reinicie o PC**.
4. Confira a **saída de som** do Windows (ícone de volume → saída): ela deve continuar sendo o seu **fone**.
   O VB-Cable às vezes vira a saída padrão ao ser instalado; se isso acontecer, você não ouve nada do PC.

## 2. Celular (Android 8 ou superior)

Escolha **uma** das formas:

**A) Pelo navegador do celular (mais simples)**
1. No celular, abra [github.com/Anthonypc23/mic-bridge/releases/latest](https://github.com/Anthonypc23/mic-bridge/releases/latest) e baixe o `mic-bridge.apk`.
   (O repositório é privado: faça login no GitHub no navegador do celular. Outra opção é mandar o `.apk` do PC para o celular, por exemplo pelo Google Drive ou WhatsApp.)
2. Abra o arquivo baixado. Se o Android pedir, permita **"Instalar apps desconhecidos"** para o navegador.
3. Toque em **Instalar**. (O Play Protect pode avisar que o app é desconhecido: toque em **Instalar mesmo assim**. É o seu próprio app.)

**B) Pelo cabo USB**
1. Ative a **Depuração USB** no celular ([como fazer](USB.md#ativar-a-depuração-usb)).
2. Ligue o cabo e dê duplo clique em **`Instalar no celular (USB).bat`**.

## 3. Primeiro uso

1. No celular, abra o **mic-bridge** e toque em **Conectar**.
2. Permita o acesso ao **microfone** e às **notificações**.
3. Se aparecer o aviso **"Economia de bateria ativa"**, toque em **Permitir** → **Permitir**.
   Isso é o que impede o Android de cortar a conexão com a tela apagada.
4. Em poucos segundos o status fica **verde: "Conectado a <nome do PC>"**, e o ícone no PC também fica verde.
5. No **Discord / OBS / jogo**, escolha como microfone:
   **`CABLE Output (VB-Audio Virtual Cable)`**

Pronto. Pode apagar a tela do celular: a transmissão continua (há uma notificação fixa com **Mudo** e **Parar**).

### Dicas
- **Mudo rápido:** clique com o botão esquerdo no ícone do PC, ou use o botão **Mudo** da notificação no celular.
- **Volume:** clique com o botão direito no ícone do PC → **Volume** (até 200%).
- **Mais estável:** use o cabo USB ([guia](USB.md)). No modo **Automático**, o app usa o cabo quando ele está ligado e o Wi-Fi quando não está.
- Se você não usa mais o AudioRelay, desative o início automático dele para não confundir os dois.

Algo deu errado? Veja [Solução de problemas](PROBLEMAS.md).
