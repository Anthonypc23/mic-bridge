# Solução de problemas

## Ícone do PC

| Ícone | Significado | O que fazer |
|---|---|---|
| ⚪ cinza | Aguardando o celular | Abra o app no celular e toque em **Conectar** |
| 🟢 verde | Conectado | — |
| 🟡 amarelo | A conexão caiu, aguardando o celular voltar | Normalmente volta sozinho em poucos segundos |
| 🔴 vermelho | Erro | Passe o mouse no ícone para ver a mensagem (tabela abaixo) |
| riscado | Mudo | Clique com o botão esquerdo no ícone |

## Problemas comuns

| Sintoma | Causa provável | Solução |
|---|---|---|
| Ícone vermelho: **"VB-Cable não encontrado"** | O driver do microfone virtual não está instalado | Rode o `Instalar.bat` de novo (ele instala o VB-Cable) e reinicie o PC |
| Celular fica em **"Procurando o PC…"** | O PC está bloqueando a rede, ou estão em redes diferentes | 1) Rode o `Instalar.bat` (cria a regra de firewall). 2) Confira se o celular está no Wi-Fi da mesma casa (não nos dados móveis). 3) Digite o IP do PC no campo **"IP do PC"** do app (veja abaixo). 4) Use o cabo USB |
| Conectado, mas o Discord não ouve nada | O microfone errado está selecionado | No Discord: Configurações → Voz e vídeo → Dispositivo de entrada → **CABLE Output (VB-Audio Virtual Cable)** |
| Conectado, mas o som está mudo | O mudo está ligado (no PC ou no celular) | Clique no ícone do PC / toque em **Som** no app |
| Não ouço mais nada do PC | O VB-Cable virou a saída padrão | Ícone de volume do Windows → escolha o seu fone como saída |
| Voz baixa | — | Botão direito no ícone → **Volume** → 150% ou 200% |
| Voz robótica / cortando | Wi-Fi fraco ou congestionado | Aproxime-se do roteador, use Wi-Fi 5 GHz ou o cabo USB |
| Cai depois de um tempo com a tela apagada | Economia de bateria do Android | No app, toque em **Permitir** no aviso de bateria. Em celulares Samsung: Configurações → Bateria → Limites de uso em segundo plano → remova o mic-bridge de "Apps em suspensão" |
| Celular mostra **"Versão incompatível"** | Os apps do PC e do celular são de versões diferentes | Instale a versão mais nova dos dois (mesma release) |
| Eco ou ruído | — | Ative **"Redução de ruído e eco"** no app (já vem ativado) |

## Descobrir o IP do PC
No PC, abra o PowerShell e rode:
```powershell
(Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.PrefixOrigin -eq 'Dhcp' }).IPAddress
```
Digite o número que aparecer (ex.: `192.168.0.10`) no campo **"IP do PC (opcional)"** do app.

## Logs
- **PC:** botão direito no ícone → **Abrir pasta de logs** (`%LOCALAPPDATA%\mic-bridge\logs\mic-bridge.log`).
  Cada desconexão registra uma linha como:
  `pacotes recebidos: 30000, perdidos: 12, buffer vazio: 3x`
  (muitos "perdidos" = Wi-Fi ruim; muitos "buffer vazio" = os pacotes chegam com atraso irregular).
- **Celular (pelo cabo USB):** `adb logcat -s mic-bridge`
