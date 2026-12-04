<#
.SYNOPSIS
  Builds the per-user Windows installer (windows/Installer/Output/PCLink-Setup-<version>.exe):
  self-contained agent + launcher, preconfigured for the public PC Link server, with the PC Link icon.
.DESCRIPTION
  Needs: .NET SDK and Inno Setup 6 (ISCC.exe on PATH, in Program Files or in %LOCALAPPDATA%\Programs).
  -ServerUrl is the HTTPS server the agent connects to (see scripts/deploy-server.ps1).
  With -Publish, copies the installer to website/public/dl and rewrites SHA256SUMS.txt and latest.json
  (an Android APK already in website/public/dl is kept in the manifest).
.EXAMPLE
  ./scripts/build-installer.ps1 -ServerUrl https://152-67-10-20.sslip.io -Publish
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [ValidatePattern('^https://')] [string] $ServerUrl,
    [string] $Version = '0.1.0-preview.1',
    [switch] $Publish
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$inst = Join-Path $repo 'windows/Installer'
$stage = Join-Path $inst 'Staging'

$iscc = @(
    (Get-Command iscc -ErrorAction SilentlyContinue).Source,
    "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe",
    "$env:ProgramFiles\Inno Setup 6\ISCC.exe",
    "$env:LOCALAPPDATA\Programs\Inno Setup 6\ISCC.exe"
) | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
if (-not $iscc) { throw 'Inno Setup 6 (ISCC.exe) not found.' }

Remove-Item -Recurse -Force $stage -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $stage | Out-Null

Write-Host 'Agent: dotnet publish (self-contained win-x64)...'
dotnet publish (Join-Path $repo 'windows/PCLink.Agent/PCLink.Agent.csproj') -c Release -r win-x64 --self-contained true `
    -p:DebugType=none -p:InformationalVersion=$Version -o "$stage\Agent" --nologo -v quiet
if ($LASTEXITCODE -ne 0) { throw 'dotnet publish failed.' }

Copy-Item "$inst\PCLink.ps1" $stage
[IO.File]::WriteAllText("$stage\server.url", $ServerUrl.TrimEnd('/'))
Copy-Item (Join-Path $repo 'windows/Packaging/README.txt') $stage
Copy-Item (Join-Path $repo 'LICENSE') $stage -ErrorAction SilentlyContinue

Write-Host 'Installer: Inno Setup...'
& $iscc /Q "/DAppVersion=$Version" "$inst\PCLink.iss"
if ($LASTEXITCODE -ne 0) { throw 'ISCC failed.' }
$exe = Join-Path $inst "Output/PCLink-Setup-$Version.exe"
Write-Host "Wrote $exe ($([math]::Round((Get-Item $exe).Length / 1MB, 1)) MB)"

if ($Publish) {
    $dl = Join-Path $repo 'website/public/dl'
    New-Item -ItemType Directory -Force $dl | Out-Null
    Get-ChildItem $dl -Include 'PCLink-Setup-*.exe', 'PCLink-Windows-*.zip' -File -Recurse | Remove-Item -Force
    Copy-Item $exe $dl
    & (Join-Path $PSScriptRoot 'write-downloads-manifest.ps1') -Version $Version
}
