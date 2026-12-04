# PC Link (developer preview) launcher.
# Starts this PC's own PC Link server and the agent in this visible window. The agent shows a connection code:
# typing it in the phone app connects the phone as the server's only owner (no address, no password).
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

$tailscale = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object { $_.IPAddress -like '100.*' -and $_.InterfaceAlias -like '*Tailscale*' })
Write-Host '  Servidor pronto.' -ForegroundColor Green
Write-Host '  No celular, abra o app PC Link e digite o CODIGO DE CONEXAO que aparece abaixo.' -ForegroundColor Gray
Write-Host '  Confira se a impressao digital no celular e a mesma desta janela.' -ForegroundColor Gray
if ($tailscale.Count -eq 0) {
    Write-Host '  Para usar fora de casa, instale o Tailscale no PC e no celular (veja o guia no site).' -ForegroundColor DarkGray
}
Write-Host '  Feche esta janela para parar o PC Link.' -ForegroundColor DarkGray
Write-Host ''

$env:PCLINK_DATA_DIR = $data
Set-Location $data
& (Join-Path $app 'Agent\PCLink.Agent.exe')
