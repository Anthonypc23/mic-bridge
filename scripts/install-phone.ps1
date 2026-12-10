# Instala o app no celular pelo cabo USB (precisa da "Depuração USB" ativa no celular).
$ErrorActionPreference = 'Stop'
$apk = Join-Path $PSScriptRoot 'mic-bridge.apk'
if (-not (Test-Path $apk)) { $apk = Join-Path $PSScriptRoot '..\android\app\build\outputs\apk\release\app-release.apk' }

$adb = $null
$candidates = @("$env:ANDROID_HOME\platform-tools\adb.exe", "$env:USERPROFILE\dev-tools\android-sdk\platform-tools\adb.exe")
$fromPath = Get-Command adb.exe -ErrorAction SilentlyContinue
if ($fromPath) { $candidates += $fromPath.Source }
foreach ($c in $candidates) { if ($c -and (Test-Path $c)) { $adb = $c; break } }

if (-not $adb) {
    Write-Host "adb não encontrado. Copie o mic-bridge.apk para o celular e abra o arquivo por lá."
    Read-Host "Enter para fechar"
    exit 1
}
Write-Host "Procurando o celular pelo cabo USB..."
Write-Host "(se aparecer 'Permitir depuração USB?' no celular, toque em Permitir)"
& $adb wait-for-device
& $adb install -r $apk
if ($LASTEXITCODE -eq 0) {
    Write-Host "App instalado! Abrindo no celular..." -ForegroundColor Green
    & $adb shell monkey -p io.github.anthonypc23.micbridge -c android.intent.category.LAUNCHER 1 | Out-Null
} else {
    Write-Host "Falha na instalação (veja a mensagem acima)." -ForegroundColor Red
}
Read-Host "Enter para fechar"
