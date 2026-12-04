<#
.SYNOPSIS
  Builds the Windows developer-preview zip (self-contained agent + install scripts) and publishes it to
  website/public/dl together with SHA256SUMS.txt and latest.json, which the website's Downloads page reads.
.EXAMPLE
  ./scripts/package-windows-preview.ps1
#>
[CmdletBinding()]
param(
    [string] $Version = '0.1.0-preview.1',
    [string] $OutDir
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
if (-not $OutDir) { $OutDir = Join-Path $repo 'website/public/dl' }

$staging = Join-Path ([IO.Path]::GetTempPath()) ("pclink-pkg-" + [guid]::NewGuid().ToString('N'))
$pkgRoot = Join-Path $staging "PCLink-Windows-$Version"
New-Item -ItemType Directory -Force -Path $pkgRoot | Out-Null

try {
    Write-Host "Publishing the agent ($Version, self-contained win-x64)..."
    dotnet publish (Join-Path $repo 'windows/PCLink.Agent/PCLink.Agent.csproj') -c Release -r win-x64 --self-contained true `
        -p:DebugType=none -p:InformationalVersion=$Version -o (Join-Path $pkgRoot 'Agent') --nologo -v quiet
    if ($LASTEXITCODE -ne 0) { throw 'dotnet publish failed.' }

    Copy-Item (Join-Path $repo 'windows/Packaging/*') $pkgRoot
    Copy-Item (Join-Path $repo 'LICENSE') $pkgRoot -ErrorAction SilentlyContinue

    New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
    Get-ChildItem $OutDir -Filter 'PCLink-Windows-*.zip' | Remove-Item -Force
    $zipName = "PCLink-Windows-$Version.zip"
    $zip = Join-Path $OutDir $zipName
    # Not Compress-Archive: on Windows PowerShell 5.1 it writes entry names with '\', which the zip spec forbids
    # and non-Windows extractors turn into flat file names. Build the entries ourselves with '/' separators.
    Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::Open($zip, [IO.Compression.ZipArchiveMode]::Create)
    try {
        $base = $staging.TrimEnd('\', '/').Length + 1
        Get-ChildItem $pkgRoot -Recurse -File | Sort-Object FullName | ForEach-Object {
            $entry = $_.FullName.Substring($base).Replace('\', '/')
            [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $_.FullName, $entry, [IO.Compression.CompressionLevel]::Optimal)
        }
    }
    finally { $archive.Dispose() }

    $hash = (Get-FileHash $zip -Algorithm SHA256).Hash.ToLowerInvariant()
    $size = (Get-Item $zip).Length
    "$hash  $zipName" | Set-Content -Path (Join-Path $OutDir 'SHA256SUMS.txt') -Encoding ascii -NoNewline

    $manifest = [ordered]@{
        version     = $Version
        channel     = 'preview'
        publishedAt = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
        files       = @(
            [ordered]@{ platform = 'windows'; name = $zipName; url = "/dl/$zipName"; size = $size; sha256 = $hash }
        )
        checksumsUrl = '/dl/SHA256SUMS.txt'
    }
    # Write without a BOM (Windows PowerShell's -Encoding utf8 adds one).
    [IO.File]::WriteAllText((Join-Path $OutDir 'latest.json'), ($manifest | ConvertTo-Json -Depth 5), (New-Object Text.UTF8Encoding($false)))
    Write-Host "Wrote $zip ($([math]::Round($size / 1MB, 1)) MB), sha256 $hash"
}
finally {
    Remove-Item -Recurse -Force $staging -ErrorAction SilentlyContinue
}
