# Desinstalador do mic-bridge (PC). Não remove o VB-Cable.
$ErrorActionPreference = 'Continue'
$isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $isAdmin) {
    Start-Process powershell.exe -Verb RunAs -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""
    exit
}
Get-Process mic-bridge -ErrorAction SilentlyContinue | Stop-Process -Force
Remove-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run' -Name 'mic-bridge' -ErrorAction SilentlyContinue
Get-NetFirewallRule -DisplayName 'mic-bridge*' -ErrorAction SilentlyContinue | Remove-NetFirewallRule
Remove-Item (Join-Path ([Environment]::GetFolderPath('Programs')) 'mic-bridge.lnk') -ErrorAction SilentlyContinue
Remove-Item (Join-Path $env:LOCALAPPDATA 'Programs\mic-bridge') -Recurse -Force -ErrorAction SilentlyContinue
Write-Host "mic-bridge removido. (A configuração em %APPDATA%\mic-bridge e os logs em %LOCALAPPDATA%\mic-bridge foram mantidos.)"
Read-Host "Pressione Enter para fechar"
