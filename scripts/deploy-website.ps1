<#
.SYNOPSIS
  Builds the website and deploys it (with the Windows preview in /dl) to the "pclink" Vercel project
  of the Mayck Mitchell team: https://pclink-gamma.vercel.app
.DESCRIPTION
  Uses the Vercel CLI's own login (run `npx vercel login` once). The project and team ids are not secrets.
  Run ./scripts/package-windows-preview.ps1 first when the agent changed.
#>
[CmdletBinding()]
param([switch] $Preview)
$ErrorActionPreference = 'Stop'
$web = Join-Path (Split-Path $PSScriptRoot -Parent) 'website'

if (-not (Test-Path (Join-Path $web 'public/dl/latest.json'))) {
    Write-Warning 'No Windows build in website/public/dl: the Downloads page will show "no releases yet".'
}

Push-Location $web
try {
    npm run build
    if ($LASTEXITCODE -ne 0) { throw 'Website build failed.' }
    $env:VERCEL_ORG_ID = 'team_4idotw5IvVCmPs3YysV1zPbc'      # Mayck Mitchell
    $env:VERCEL_PROJECT_ID = 'prj_W2OGAzCHKJyZ02wuJPeKhLRINFO6'  # pclink
    # --archive=tgz: the installer is larger than Vercel's 100 MB per-file upload limit for plain uploads.
    # Explicit branches instead of splatting: Windows PowerShell 5.1 mangled the splatted args ("more than one path").
    Push-Location dist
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
