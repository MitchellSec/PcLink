<#
.SYNOPSIS
  Deploys (or updates) the public PC Link server on an Ubuntu VM: backend + PostgreSQL + Caddy (HTTPS).
.DESCRIPTION
  Uploads backend/ sources and infrastructure/ to /opt/pclink and runs scripts/server/setup.sh there.
  Secrets are generated on the server on the first run and never leave it.
  Default domain: <ip-with-dashes>.sslip.io (public DNS that maps to the IP; Caddy gets a Let's Encrypt cert).
.EXAMPLE
  ./scripts/deploy-server.ps1 -Ip 152.67.10.20
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Ip,
    [string] $Domain,
    [string] $User = 'ubuntu',
    [string] $Key = (Join-Path $env:USERPROFILE '.ssh\pclink_oracle')
)
$ErrorActionPreference = 'Stop'
if (-not $Domain) { $Domain = ($Ip -replace '\.', '-') + '.sslip.io' }
$repo = Split-Path $PSScriptRoot -Parent
$tgz = Join-Path $env:TEMP 'pclink-server.tgz'
$ssh = @('-i', $Key, '-o', 'StrictHostKeyChecking=accept-new', '-o', 'ConnectTimeout=15')

Write-Host "Packing sources..."
Push-Location $repo
try {
    tar -czf $tgz --exclude=backend/target --exclude=infrastructure/docker/.env `
        backend infrastructure/docker infrastructure/coturn scripts/server
    if ($LASTEXITCODE -ne 0) { throw 'tar failed.' }
} finally { Pop-Location }

Write-Host "Uploading to $User@$Ip..."
scp @ssh -q $tgz "${User}@${Ip}:/tmp/pclink-server.tgz"
if ($LASTEXITCODE -ne 0) { throw 'scp failed.' }
Remove-Item $tgz

$remote = "sudo mkdir -p /opt/pclink && sudo tar -xzf /tmp/pclink-server.tgz -C /opt/pclink && rm /tmp/pclink-server.tgz && " +
          "sudo bash /opt/pclink/scripts/server/setup.sh $Domain"
ssh @ssh "${User}@${Ip}" $remote
if ($LASTEXITCODE -ne 0) { throw 'Remote setup failed.' }
Write-Host "Server: https://$Domain"
