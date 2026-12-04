# PC Link (developer preview) launcher.
# Runs the agent in this visible window, connected to the PC Link server (server.url, set at build time).
# Closing this window stops the agent: the window is the on-screen indicator that PC Link is running.
$ErrorActionPreference = 'Stop'
$app  = $PSScriptRoot
$data = Join-Path $env:LOCALAPPDATA 'PCLink'
$host.UI.RawUI.WindowTitle = 'PC Link'
New-Item -ItemType Directory -Force $data, "$data\logs" | Out-Null

$server = (Get-Content (Join-Path $app 'server.url') -Raw).Trim().TrimEnd('/')
$agentConfig = Join-Path $data 'agent.json'
$current = $null
if (Test-Path $agentConfig) {
    try { $current = (Get-Content $agentConfig -Raw | ConvertFrom-Json).backendUrl } catch { $current = $null }
}
# First run, or an install from before the public server (it used a local server on port 18080): point the agent
# at the public server and pair again (the old pairing belonged to the local server).
if (-not $current -or $current -match '^http://localhost:18080/?$') {
    Remove-Item (Join-Path $data 'device.key') -Force -ErrorAction SilentlyContinue
    [IO.File]::WriteAllText($agentConfig, "{ `"backendUrl`": `"$server`" }")
    $current = $server
}
# The previous preview ran a hidden local server; stop it if it is still running.
Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction SilentlyContinue |
    Where-Object { $_.ExecutablePath -like "$app\runtime\*" } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }

Write-Host ''
Write-Host '  PC Link  ' -BackgroundColor DarkYellow -ForegroundColor Black -NoNewline
Write-Host '  preview para desenvolvedores' -ForegroundColor DarkGray
Write-Host ''
Write-Host "  Servidor: $current" -ForegroundColor Gray
Write-Host '  No app Android: crie sua conta (ou entre), toque em "Parear um PC" e digite o codigo abaixo.' -ForegroundColor Gray
Write-Host '  Confira se a impressao digital no celular e a mesma mostrada aqui.' -ForegroundColor Gray
Write-Host '  Funciona em qualquer rede: Wi-Fi diferente ou dados moveis.' -ForegroundColor Gray
Write-Host '  Feche esta janela para parar o PC Link.' -ForegroundColor DarkGray
Write-Host ''

$env:PCLINK_DATA_DIR = $data
Set-Location $data
& (Join-Path $app 'Agent\PCLink.Agent.exe')
