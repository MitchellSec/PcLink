<#
.SYNOPSIS
  Rewrites website/public/dl/latest.json and SHA256SUMS.txt from the files present there:
  PCLink-Setup-*.exe (windows) and PCLink-Android-*.apk (android). The Downloads page reads latest.json.
#>
[CmdletBinding()]
param([string] $Version = '0.1.0-preview.1')
$ErrorActionPreference = 'Stop'
$dl = Join-Path (Split-Path $PSScriptRoot -Parent) 'website/public/dl'

$files = @()
$sums = @()
foreach ($spec in @(@{ p = 'windows'; f = 'PCLink-Setup-*.exe' }, @{ p = 'android'; f = 'PCLink-Android-*.apk' })) {
    $f = Get-ChildItem $dl -Filter $spec.f -File | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $f) { continue }
    $hash = (Get-FileHash $f.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    $files += [ordered]@{ platform = $spec.p; name = $f.Name; url = "/dl/$($f.Name)"; size = $f.Length; sha256 = $hash }
    $sums += "$hash  $($f.Name)"
}
if ($files.Count -eq 0) { throw "No installer or APK in $dl." }

[IO.File]::WriteAllText((Join-Path $dl 'SHA256SUMS.txt'), ($sums -join "`n") + "`n", (New-Object Text.UTF8Encoding($false)))
$manifest = [ordered]@{
    version      = $Version
    channel      = 'preview'
    publishedAt  = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
    files        = $files
    checksumsUrl = '/dl/SHA256SUMS.txt'
}
# Without a BOM (Windows PowerShell's -Encoding utf8 adds one). @() keeps a one-element array an array.
[IO.File]::WriteAllText((Join-Path $dl 'latest.json'), ($manifest | ConvertTo-Json -Depth 5), (New-Object Text.UTF8Encoding($false)))
Write-Host "latest.json: $($files.Count) file(s)"
