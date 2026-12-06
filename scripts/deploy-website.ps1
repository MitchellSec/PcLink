<#
.SYNOPSIS
  Builds the website and deploys it to the "pclink" Vercel project of the Mayck Mitchell team:
  https://pclink-gamma.vercel.app
.DESCRIPTION
  Publishes in /dl: the source code (PcLink-source.zip, `git archive` of HEAD: committed files only, so nothing
  git-ignored such as keystores or .env can leak), the Android app (PCLink-Android.apk, the signed release build
  in android/app/build/outputs/apk/release) and SHA256SUMS.txt. No Windows binary: the PC side is built from the code.
  Uses the Vercel CLI's own login (run `npx vercel login` once). The project and team ids are not secrets.
  -OutsideGit deploys a copy of the built site from a folder outside the repository, so Vercel attributes the
  deployment to the signed-in CLI account instead of the last commit's author (approved by the owner on 2026-12-06,
  while the GitHub account cannot be linked to Vercel).
  -GithubRepo sets the public repository the site links to (owner/name).
#>
[CmdletBinding()]
param([switch] $Preview, [switch] $OutsideGit, [string] $GithubRepo = 'MitchellSec/PcLink')
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$web = Join-Path $repo 'website'
$dl = Join-Path $web 'public/dl'

if (git -C $repo status --porcelain) { Write-Warning 'Uncommitted changes are NOT in the published source ZIP (it is built from HEAD).' }
$apk = Join-Path $repo 'android/app/build/outputs/apk/release/app-release.apk'
if (-not (Test-Path $apk)) { throw 'No release APK: run "./gradlew assembleRelease" in android/ first.' }

Remove-Item -Recurse -Force $dl -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $dl | Out-Null
git -C $repo archive --format=zip --prefix=PcLink/ -o (Join-Path $dl 'PcLink-source.zip') HEAD
if ($LASTEXITCODE -ne 0) { throw 'git archive failed.' }
Copy-Item $apk (Join-Path $dl 'PCLink-Android.apk')
# The PDF manual of the latest release bundle (scripts/release-bundle.ps1), when there is one.
$manual = Get-ChildItem (Join-Path $repo 'release') -Recurse -Filter 'Manual-PC-Link-*.pdf' -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
if ($manual) {
    Copy-Item $manual.FullName (Join-Path $dl $manual.Name)
    # The ready-to-install bundle of the same release (installer + APK + manual + checksums).
    Get-ChildItem $manual.DirectoryName -Filter 'PCLink-*.zip' | Copy-Item -Destination $dl
}
Get-ChildItem $dl -File | Where-Object Name -ne 'SHA256SUMS.txt' | ForEach-Object {
    '{0}  {1}' -f (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant(), $_.Name
} | Set-Content (Join-Path $dl 'SHA256SUMS.txt') -Encoding ascii

# In-app update manifest (android AppUpdater): version from the release build's metadata, checksum of the APK.
$meta = Get-Content (Join-Path (Split-Path $apk) 'output-metadata.json') -Raw | ConvertFrom-Json
$element = $meta.elements | Select-Object -First 1
$site = 'https://pclink-gamma.vercel.app'
[ordered]@{
    versionCode = [int]$element.versionCode
    versionName = [string]$element.versionName
    apkUrl      = "$site/dl/PCLink-Android.apk"
    sha256      = (Get-FileHash (Join-Path $dl 'PCLink-Android.apk') -Algorithm SHA256).Hash.ToLowerInvariant()
} | ConvertTo-Json | Set-Content (Join-Path $dl 'android-update.json') -Encoding ascii

Push-Location $web
try {
    $env:VITE_GITHUB_REPO = $GithubRepo
    npm run build
    if ($LASTEXITCODE -ne 0) { throw 'Website build failed.' }
    $env:VERCEL_ORG_ID = 'team_4idotw5IvVCmPs3YysV1zPbc'      # Mayck Mitchell
    $env:VERCEL_PROJECT_ID = 'prj_W2OGAzCHKJyZ02wuJPeKhLRINFO6'  # pclink
    # --archive=tgz: one upload instead of one request per file.
    # Explicit branches instead of splatting: Windows PowerShell 5.1 mangled the splatted args ("more than one path").
    $from = 'dist'
    if ($OutsideGit) {
        $from = Join-Path $env:TEMP 'pclink-site-deploy'
        Remove-Item -Recurse -Force $from -ErrorAction SilentlyContinue
        Copy-Item -Recurse dist $from
    }
    Push-Location $from
    # npx/vercel write notices to stderr; with 'Stop' (and output redirected) PowerShell 5.1 turns them into a
    # terminating NativeCommandError before anything uploads. Success is judged by $LASTEXITCODE instead.
    $ErrorActionPreference = 'Continue'
    try {
        if ($Preview) { npx --yes vercel@latest deploy . --archive=tgz --yes }
        else { npx --yes vercel@latest deploy . --prod --archive=tgz --yes }
        if ($LASTEXITCODE -ne 0) { throw 'Vercel deploy failed.' }
    }
    finally {
        Remove-Item -Recurse -Force .vercel, .env.local -ErrorAction SilentlyContinue
        Pop-Location
    }
}
finally { Pop-Location }
