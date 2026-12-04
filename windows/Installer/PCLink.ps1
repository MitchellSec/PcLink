# PC Link (developer preview) launcher.
# Starts the bundled local backend (if it is not running yet) and the agent in this visible window.
# Closing this window stops the agent: the window is the on-screen indicator that PC Link is running.
$ErrorActionPreference = 'Stop'
$app  = $PSScriptRoot
$data = Join-Path $env:LOCALAPPDATA 'PCLink'
$port = 18080
$host.UI.RawUI.WindowTitle = 'PC Link'
New-Item -ItemType Directory -Force $data, "$data\backend", "$data\logs" | Out-Null

# Per-install JWT secret: the backend listens on the local network, so the dev default must never be used.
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
Write-Host '  preview para desenvolvedores' -ForegroundColor DarkGray
Write-Host ''

if (-not (Test-Backend)) {
    Write-Host '  Iniciando o servidor local...' -ForegroundColor DarkGray
    $env:PCLINK_JWT_SECRET = (Get-Content $secretFile -Raw)
    Start-Process (Join-Path $app 'runtime\bin\java.exe') `
        -ArgumentList '-Xmx256m', '-jar', "`"$app\backend\pclink-backend.jar`"", '--spring.profiles.active=dev', "--server.port=$port" `
        -WorkingDirectory "$data\backend" -WindowStyle Hidden `
        -RedirectStandardOutput "$data\logs\backend.log" -RedirectStandardError "$data\logs\backend.err.log"
    Remove-Item Env:PCLINK_JWT_SECRET
    $t = 0
    while (-not (Test-Backend) -and $t -lt 120) { Start-Sleep 1; $t++ }
    if (-not (Test-Backend)) {
        Write-Host "  O servidor local nao iniciou. Veja $data\logs\backend.err.log" -ForegroundColor Red
        Read-Host '  Enter para sair'
        exit 1
    }
}

$ips = @(Get-NetIPConfiguration -ErrorAction SilentlyContinue | Where-Object { $_.IPv4DefaultGateway } |
    ForEach-Object { $_.IPv4Address.IPAddress })
Write-Host '  Servidor pronto.' -ForegroundColor Green
if ($ips.Count -gt 0) {
    Write-Host '  No app Android (mesma rede Wi-Fi), use o servidor:' -ForegroundColor Gray
    foreach ($ip in $ips) { Write-Host "      http://${ip}:$port" -ForegroundColor White }
}
Write-Host ''
Write-Host '  O codigo de pareamento aparece abaixo. Digite-o no app e confira a impressao digital.' -ForegroundColor Gray
Write-Host '  Feche esta janela para parar o PC Link.' -ForegroundColor DarkGray
Write-Host ''

$env:PCLINK_DATA_DIR = $data
Set-Location $data
& (Join-Path $app 'Agent\PCLink.Agent.exe')
