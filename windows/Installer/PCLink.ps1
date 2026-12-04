# PC Link (developer preview) launcher.
# Starts this PC's own PC Link server and the agent in this visible window. The server accepts only one account
# (the owner's): after you create yours, nobody else can register.
# The window is the indicator that PC Link is running. Closing it stops the agent AND the server (they share
# this console). With "Start with Windows" chosen in the installer, Windows opens this window minimized at sign-in.
$ErrorActionPreference = 'Stop'
$app  = $PSScriptRoot
$data = Join-Path $env:LOCALAPPDATA 'PCLink'
$port = 18080
$host.UI.RawUI.WindowTitle = 'PC Link'
New-Item -ItemType Directory -Force $data, "$data\backend", "$data\logs" | Out-Null

# Per-install JWT secret: the server listens on the network, so the dev default must never be used.
$secretFile = Join-Path $data 'backend\jwt.secret'
if (-not (Test-Path $secretFile)) {
    $bytes = New-Object byte[] 48
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    [Convert]::ToBase64String($bytes) | Set-Content $secretFile -Encoding ascii -NoNewline
}
$agentConfig = Join-Path $data 'agent.json'
if (-not (Test-Path $agentConfig)) {
    [IO.File]::WriteAllText($agentConfig, "{ `"backendUrl`": `"http://localhost:$port`" }")
}

function Test-Backend {
    try { (Invoke-RestMethod "http://localhost:$port/actuator/health" -TimeoutSec 2).status -eq 'UP' } catch { $false }
}

Write-Host ''
Write-Host '  PC Link  ' -BackgroundColor DarkYellow -ForegroundColor Black -NoNewline
Write-Host '  servidor pessoal neste PC' -ForegroundColor DarkGray
Write-Host ''

if (-not (Test-Backend)) {
    Write-Host '  Iniciando o servidor...' -ForegroundColor DarkGray
    $env:PCLINK_JWT_SECRET = (Get-Content $secretFile -Raw)
    $env:PCLINK_REGISTRATION = 'first-user-only'
    # -NoNewWindow keeps the server attached to this console, so closing the window stops it too.
    Start-Process (Join-Path $app 'runtime\bin\java.exe') -NoNewWindow `
        -ArgumentList '-Xmx256m', '-jar', "`"$app\backend\pclink-backend.jar`"", '--spring.profiles.active=dev', "--server.port=$port" `
        -WorkingDirectory "$data\backend" `
        -RedirectStandardOutput "$data\logs\backend.log" -RedirectStandardError "$data\logs\backend.err.log"
    Remove-Item Env:PCLINK_JWT_SECRET, Env:PCLINK_REGISTRATION
    $t = 0
    while (-not (Test-Backend) -and $t -lt 120) { Start-Sleep 1; $t++ }
    if (-not (Test-Backend)) {
        Write-Host "  O servidor nao iniciou. Veja $data\logs\backend.err.log" -ForegroundColor Red
        Read-Host '  Enter para sair'
        exit 1
    }
}

$lan = @(Get-NetIPConfiguration -ErrorAction SilentlyContinue | Where-Object { $_.IPv4DefaultGateway } |
    ForEach-Object { $_.IPv4Address.IPAddress })
$tailscale = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object { $_.IPAddress -like '100.*' -and $_.InterfaceAlias -like '*Tailscale*' } | ForEach-Object { $_.IPAddress })
Write-Host '  Servidor pronto. Endereco para digitar no app Android:' -ForegroundColor Green
foreach ($ip in $lan) { Write-Host "      http://${ip}:$port" -ForegroundColor White -NoNewline; Write-Host '   (mesma rede Wi-Fi)' -ForegroundColor DarkGray }
if ($tailscale.Count -gt 0) {
    foreach ($ip in $tailscale) { Write-Host "      http://${ip}:$port" -ForegroundColor White -NoNewline; Write-Host '   (qualquer rede, com Tailscale)' -ForegroundColor DarkGray }
} else {
    Write-Host '  Para usar fora de casa, instale o Tailscale no PC e no celular (veja o guia no site).' -ForegroundColor DarkGray
}
Write-Host ''
Write-Host '  So a primeira conta criada neste servidor (a sua) pode entrar.' -ForegroundColor Gray
Write-Host '  O codigo de pareamento aparece abaixo. Digite-o no app e confira a impressao digital.' -ForegroundColor Gray
Write-Host '  Feche esta janela para parar o PC Link.' -ForegroundColor DarkGray
Write-Host ''

$env:PCLINK_DATA_DIR = $data
Set-Location $data
& (Join-Path $app 'Agent\PCLink.Agent.exe')
