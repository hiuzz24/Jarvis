param([switch]$Stop, [switch]$ExistingOnly)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

if (-not (Get-Command docker.exe -ErrorAction SilentlyContinue)) {
    throw 'docker.exe not found. Docker Engine and the Compose plugin are required.'
}

Import-JarvisDatabaseEnvironment
Push-Location (Join-Path $JarvisRoot 'infra')
try {
    if ($Stop) {
        docker.exe compose down
    } elseif ($ExistingOnly) {
        docker.exe compose start postgres
    } else {
        docker.exe compose up -d --wait
    }
    $result = $LASTEXITCODE
} finally {
    Pop-Location
}

exit $result

