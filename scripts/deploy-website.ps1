<#
.SYNOPSIS
  Builds the website (source code and guides only, no binaries) and deploys it to the "pclink" Vercel project
  of the Mayck Mitchell team: https://pclink-gamma.vercel.app
.DESCRIPTION
  Uses the Vercel CLI's own login (run `npx vercel login` once). The project and team ids are not secrets.
  -GithubRepo sets the public repository the site links to (owner/name).
#>
[CmdletBinding()]
param([switch] $Preview, [string] $GithubRepo = 'MitchellSec/PcLink')
$ErrorActionPreference = 'Stop'
$web = Join-Path (Split-Path $PSScriptRoot -Parent) 'website'

if (Test-Path (Join-Path $web 'public/dl')) { throw 'website/public/dl exists: the site publishes source code only, remove the binaries first.' }

Push-Location $web
try {
    $env:VITE_GITHUB_REPO = $GithubRepo
    npm run build
    if ($LASTEXITCODE -ne 0) { throw 'Website build failed.' }
    $env:VERCEL_ORG_ID = 'team_4idotw5IvVCmPs3YysV1zPbc'      # Mayck Mitchell
    $env:VERCEL_PROJECT_ID = 'prj_W2OGAzCHKJyZ02wuJPeKhLRINFO6'  # pclink
    # --archive=tgz: one upload instead of one request per file.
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
