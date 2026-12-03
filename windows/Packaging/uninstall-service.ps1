<#
.SYNOPSIS
  Removes the PC Link agent (developer preview): stops and deletes the service and its program files.
.PARAMETER RemoveData
  Also deletes %ProgramData%\PCLink (configuration, device key and logs). The PC must be paired again afterwards.
#>
[CmdletBinding()]
param([switch] $RemoveData)
$ErrorActionPreference = 'Stop'

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Run this script from an elevated PowerShell (Run as administrator).'
}

$serviceName = 'PCLinkAgent'
$service = Get-Service -Name $serviceName -ErrorAction SilentlyContinue
if ($service) {
    if ($service.Status -ne 'Stopped') { Stop-Service -Name $serviceName -Force }
    & sc.exe delete $serviceName | Out-Null
    Write-Host 'Service removed.'
}

$target = Join-Path $env:ProgramFiles 'PCLink'
if (Test-Path $target) { Remove-Item -Recurse -Force $target; Write-Host "Removed $target" }

if ($RemoveData) {
    $dataDir = Join-Path $env:ProgramData 'PCLink'
    if (Test-Path $dataDir) { Remove-Item -Recurse -Force $dataDir; Write-Host "Removed $dataDir" }
}
Write-Host 'PC Link agent uninstalled.'
