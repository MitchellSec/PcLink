<#
.SYNOPSIS
  Installs the PC Link agent (developer preview) as a Windows service.
.DESCRIPTION
  Copies the agent to %ProgramFiles%\PCLink\Agent, writes backendUrl to %ProgramData%\PCLink\agent.json,
  registers the "PCLinkAgent" service (automatic start, LocalSystem) and starts it.
  Run from an elevated PowerShell. Remove everything with uninstall-service.ps1.
.PARAMETER BackendUrl
  URL of YOUR PC Link backend (https://..., or http://localhost:8080 for a backend on this PC).
.EXAMPLE
  .\install-service.ps1 -BackendUrl https://pclink.example.com
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $BackendUrl
)
$ErrorActionPreference = 'Stop'

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Run this script from an elevated PowerShell (Run as administrator).'
}

$uri = $null
if (-not [Uri]::TryCreate($BackendUrl, [UriKind]::Absolute, [ref]$uri) -or ($uri.Scheme -notin 'https', 'http')) {
    throw "BackendUrl '$BackendUrl' is not a valid http(s) URL."
}
if ($uri.Scheme -eq 'http' -and -not $uri.IsLoopback) {
    throw 'BackendUrl must use HTTPS (plain HTTP is only allowed for localhost).'
}

$serviceName = 'PCLinkAgent'
$source = Join-Path $PSScriptRoot 'Agent'
$target = Join-Path $env:ProgramFiles 'PCLink\Agent'
$dataDir = Join-Path $env:ProgramData 'PCLink'

if (-not (Test-Path (Join-Path $source 'PCLink.Agent.exe'))) { throw "Agent files not found in $source." }

$existing = Get-Service -Name $serviceName -ErrorAction SilentlyContinue
if ($existing) {
    Write-Host 'Stopping the existing PC Link service...'
    if ($existing.Status -ne 'Stopped') { Stop-Service -Name $serviceName -Force }
}

Write-Host "Copying the agent to $target"
New-Item -ItemType Directory -Force -Path $target | Out-Null
Copy-Item -Path (Join-Path $source '*') -Destination $target -Recurse -Force

New-Item -ItemType Directory -Force -Path $dataDir | Out-Null
$configPath = Join-Path $dataDir 'agent.json'
$config = if (Test-Path $configPath) { Get-Content $configPath -Raw | ConvertFrom-Json } else { [pscustomobject]@{} }
if ($config.PSObject.Properties.Name -contains 'backendUrl') { $config.backendUrl = $uri.AbsoluteUri.TrimEnd('/') }
else { $config | Add-Member -NotePropertyName backendUrl -NotePropertyValue $uri.AbsoluteUri.TrimEnd('/') }
$config | ConvertTo-Json -Depth 10 | Set-Content -Path $configPath -Encoding utf8

$exe = Join-Path $target 'PCLink.Agent.exe'
if (-not $existing) {
    Write-Host 'Registering the PCLinkAgent service'
    New-Service -Name $serviceName -BinaryPathName "`"$exe`"" -DisplayName 'PC Link Agent' `
        -Description 'PC Link agent (developer preview): pairing, monitoring and remote access for your own phone.' `
        -StartupType Automatic | Out-Null
}
Start-Service -Name $serviceName

Write-Host ''
Write-Host 'PC Link agent installed and running.'
Write-Host "The pairing code is written to the log: $dataDir\logs"
Write-Host 'Uninstall at any time with .\uninstall-service.ps1'
