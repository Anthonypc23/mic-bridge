# Instalador do mic-bridge (PC)
# Uso: duplo clique em "Instalar.bat" (pede permissão de administrador uma vez).

$ErrorActionPreference = 'Stop'

# --- Eleva para administrador (necessário para a regra de firewall e o VB-Cable) ---
$isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $isAdmin) {
    Start-Process powershell.exe -Verb RunAs -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""
    exit
}

function Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Cyan }
function Ok($msg) { Write-Host "    OK  $msg" -ForegroundColor Green }
function Warn($msg) { Write-Host "    !!  $msg" -ForegroundColor Yellow }

try {
    $src = Join-Path $PSScriptRoot 'mic-bridge.exe'
    if (-not (Test-Path $src)) { $src = Join-Path $PSScriptRoot '..\pc\target\release\mic-bridge.exe' }
    if (-not (Test-Path $src)) { throw "mic-bridge.exe não encontrado ao lado do instalador." }

    $dir = Join-Path $env:LOCALAPPDATA 'Programs\mic-bridge'
    $exe = Join-Path $dir 'mic-bridge.exe'

    Write-Host "mic-bridge - instalação" -ForegroundColor White

    Step "Fechando a versão anterior (se estiver aberta)"
    Get-Process mic-bridge -ErrorAction SilentlyContinue | Stop-Process -Force
    Start-Sleep -Milliseconds 500
    Ok "pronto"

    Step "Copiando para $dir"
    New-Item -ItemType Directory -Force $dir | Out-Null
    Copy-Item $src $exe -Force
    Ok "mic-bridge.exe instalado"

    Step "Liberando no Firewall do Windows (UDP 50505 e 50506)"
    Get-NetFirewallRule -DisplayName 'mic-bridge*' -ErrorAction SilentlyContinue | Remove-NetFirewallRule
    New-NetFirewallRule -DisplayName 'mic-bridge (áudio e descoberta)' -Direction Inbound -Program $exe `
        -Protocol UDP -LocalPort 50505,50506 -Action Allow -Profile Any | Out-Null
    Ok "regra criada (redes privadas e públicas)"

    Step "Iniciar com o Windows"
    Set-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run' -Name 'mic-bridge' -Value "`"$exe`""
    Ok "ativado (dá para desligar no menu do ícone)"

    Step "Atalho no Menu Iniciar"
    $lnk = Join-Path ([Environment]::GetFolderPath('Programs')) 'mic-bridge.lnk'
    $sh = New-Object -ComObject WScript.Shell
    $s = $sh.CreateShortcut($lnk)
    $s.TargetPath = $exe
    $s.WorkingDirectory = $dir
    $s.Description = 'Microfone do celular no PC'
    $s.Save()
    Ok "criado"

    Step "Verificando o VB-Audio Virtual Cable (microfone virtual)"
    $needsReboot = $false
    if (Get-PnpDevice -Class AudioEndpoint -ErrorAction SilentlyContinue | Where-Object FriendlyName -match 'CABLE') {
        Ok "já instalado"
    } else {
        Warn "não instalado - baixando do site oficial (vb-audio.com)..."
        $tmp = Join-Path $env:TEMP 'mic-bridge-vbcable'
        Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue
        New-Item -ItemType Directory -Force $tmp | Out-Null
        $ProgressPreference = 'SilentlyContinue'
        $url = (Invoke-WebRequest 'https://vb-audio.com/Cable/' -UseBasicParsing).Links.href |
            Where-Object { $_ -match 'VBCABLE_Driver_Pack.*\.zip' } | Select-Object -First 1
        Invoke-WebRequest $url -OutFile "$tmp\vbcable.zip"
        Expand-Archive "$tmp\vbcable.zip" "$tmp\x" -Force
        $setup = Join-Path "$tmp\x" 'VBCABLE_Setup_x64.exe'
        $sig = Get-AuthenticodeSignature $setup
        if ($sig.Status -ne 'Valid') { throw "Assinatura do instalador do VB-Cable inválida: $($sig.Status)" }
        Write-Host "    Na janela que abrir, clique em 'Install Driver' e depois em OK." -ForegroundColor White
        Start-Process $setup -Wait
        if (Get-PnpDevice -Class AudioEndpoint -ErrorAction SilentlyContinue | Where-Object FriendlyName -match 'CABLE') {
            Ok "VB-Cable instalado"
            $needsReboot = $true
        } else {
            Warn "o VB-Cable não foi instalado. Rode este instalador de novo quando quiser."
        }
    }

    Step "Abrindo o mic-bridge"
    # Abre pelo Explorer para o app NÃO rodar como administrador.
    Start-Process explorer.exe -ArgumentList "`"$exe`""
    Ok "o ícone de microfone aparece perto do relógio (pode estar escondido na setinha ^)"

    Write-Host "`n------------------------------------------------------------" -ForegroundColor White
    Write-Host " Pronto! Próximos passos:" -ForegroundColor White
    Write-Host "  1. Instale o mic-bridge.apk no celular e toque em Conectar."
    Write-Host "  2. No Discord/OBS/jogo, escolha o microfone:"
    Write-Host "       'CABLE Output (VB-Audio Virtual Cable)'"
    Write-Host "  3. Confira se a SAÍDA de som do Windows continua sendo o seu fone"
    Write-Host "     (o VB-Cable às vezes vira a saída padrão ao ser instalado)."
    if ($needsReboot) { Write-Host "`n  Recomendado: reinicie o PC para concluir a instalação do VB-Cable." -ForegroundColor Yellow }
    Write-Host "------------------------------------------------------------"
} catch {
    Write-Host "`nERRO: $($_.Exception.Message)" -ForegroundColor Red
}
Read-Host "`nPressione Enter para fechar"
