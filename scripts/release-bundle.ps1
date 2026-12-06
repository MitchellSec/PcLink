<#
.SYNOPSIS
  Builds the release bundle: PCLink-<version>.zip with the Windows installer, the signed Android APK, the PDF manual
  and SHA256SUMS.txt. Output: release/<version>/ (git-ignored).
.DESCRIPTION
  Expects, already built:
    windows/Installer/Output/PCLink-Setup-<version>.exe   (scripts/build-installer.ps1 -Version <version>)
    android/app/build/outputs/apk/release/app-release.apk  (./gradlew assembleRelease, signed locally)
  The manual (docs/manual/manual-pt-BR.html) is printed to PDF with headless Microsoft Edge.
  Then publish with: gh release create v<version> release/<version>/* --title "PC Link <version>"
#>
[CmdletBinding()]
param([Parameter(Mandatory)] [string] $Version)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$out = Join-Path $repo "release/$Version"
$stage = Join-Path $out 'PCLink'

$setup = Join-Path $repo "windows/Installer/Output/PCLink-Setup-$Version.exe"
$apk = Join-Path $repo 'android/app/build/outputs/apk/release/app-release.apk'
foreach ($f in $setup, $apk) { if (-not (Test-Path $f)) { throw "Missing ${f}: build it first." } }
$meta = Get-Content (Join-Path (Split-Path $apk) 'output-metadata.json') -Raw | ConvertFrom-Json
$apkVersion = ($meta.elements | Select-Object -First 1).versionName
if ($apkVersion -ne $Version) { throw "The APK is $apkVersion, not $Version." }

Remove-Item -Recurse -Force $out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $stage | Out-Null
Copy-Item $setup (Join-Path $stage "PCLink-Setup-$Version.exe")
Copy-Item $apk (Join-Path $stage "PCLink-Android-$Version.apk")

$edge = @("${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe", "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe") |
    Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $edge) { throw 'Microsoft Edge not found (needed to print the manual).' }
$pdf = Join-Path $stage "Manual-PC-Link-$Version.pdf"
$html = (Resolve-Path (Join-Path $repo 'docs/manual/manual-pt-BR.html')).Path
$ErrorActionPreference = 'Continue'   # Edge writes harmless notices to stderr.
& $edge --headless=new --disable-gpu --no-pdf-header-footer "--print-to-pdf=$pdf" ("file:///" + ($html -replace '\\', '/')) 2>$null | Out-Null
$ErrorActionPreference = 'Stop'
if (-not (Test-Path $pdf)) { throw 'The manual PDF was not written.' }

$sums = Get-ChildItem $stage -File | ForEach-Object {
    '{0}  {1}' -f (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant(), $_.Name
}
$sums | Set-Content (Join-Path $stage 'SHA256SUMS.txt') -Encoding ascii

$zip = Join-Path $out "PCLink-$Version.zip"
Compress-Archive -Path (Join-Path $stage '*') -DestinationPath $zip -CompressionLevel Optimal
# Release assets: the ZIP plus each file on its own, with one checksum list for all of them.
Get-ChildItem $stage -File | Where-Object Name -ne 'SHA256SUMS.txt' | Copy-Item -Destination $out
Remove-Item -Recurse -Force $stage
Get-ChildItem $out -File | Where-Object Name -ne 'SHA256SUMS.txt' | ForEach-Object {
    '{0}  {1}' -f (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant(), $_.Name
} | Set-Content (Join-Path $out 'SHA256SUMS.txt') -Encoding ascii
Get-ChildItem $out | Format-Table Name, @{ n = 'MB'; e = { [math]::Round($_.Length / 1MB, 1) } } -AutoSize
