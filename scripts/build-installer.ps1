<#
.SYNOPSIS
  Builds the per-user Windows installer (windows/Installer/Output/PCLink-Setup-<version>.exe):
  self-contained agent + local backend + a trimmed Java runtime (jlink) + launcher, with the PC Link icon.
.DESCRIPTION
  Needs: .NET SDK, JDK 21 (jlink), Inno Setup 6 (ISCC.exe on PATH, in Program Files or in %LOCALAPPDATA%\Programs).
  With -Publish, copies the installer to website/public/dl and rewrites SHA256SUMS.txt and latest.json
  (an Android APK already in website/public/dl is kept in the manifest).
.EXAMPLE
  ./scripts/build-installer.ps1 -Publish
#>
[CmdletBinding()]
param(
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
$jlink = Get-Command jlink -ErrorAction SilentlyContinue
if (-not $jlink -and $env:JAVA_HOME) { $jlink = Get-Item (Join-Path $env:JAVA_HOME 'bin/jlink.exe') -ErrorAction SilentlyContinue }
if (-not $jlink) { throw 'jlink (JDK 21) not found.' }

Remove-Item -Recurse -Force $stage -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $stage, "$stage\backend" | Out-Null

Write-Host 'Agent: dotnet publish (self-contained win-x64)...'
dotnet publish (Join-Path $repo 'windows/PCLink.Agent/PCLink.Agent.csproj') -c Release -r win-x64 --self-contained true `
    -p:DebugType=none -p:InformationalVersion=$Version -o "$stage\Agent" --nologo -v quiet
if ($LASTEXITCODE -ne 0) { throw 'dotnet publish failed.' }

Write-Host 'Backend: maven package...'
Push-Location (Join-Path $repo 'backend')
try { & ./mvnw.cmd -q package -DskipTests; if ($LASTEXITCODE -ne 0) { throw 'Backend build failed.' } }
finally { Pop-Location }
$jar = Get-ChildItem (Join-Path $repo 'backend/target') -Filter 'pclink-backend-*.jar' |
    Where-Object { $_.Name -notlike '*plain*' } | Select-Object -First 1
Copy-Item $jar.FullName "$stage\backend\pclink-backend.jar"

Write-Host 'Java runtime: jlink...'
& $jlink.Source --add-modules java.se,jdk.unsupported,jdk.crypto.ec,jdk.zipfs,jdk.naming.dns,jdk.management `
    --strip-debug --no-man-pages --no-header-files --compress zip-6 --output "$stage\runtime"
if ($LASTEXITCODE -ne 0) { throw 'jlink failed.' }

Copy-Item "$inst\PCLink.ps1" $stage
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
