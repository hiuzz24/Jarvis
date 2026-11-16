$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

Push-Location (Join-Path $JarvisRoot 'jarvis-web')
try {
    if (-not (Test-Path -LiteralPath 'node_modules\.bin\ng.cmd')) {
        throw 'Angular dependencies missing. Run npm.cmd ci in jarvis-web.'
    }
    npm.cmd start
    $result = $LASTEXITCODE
} finally {
    Pop-Location
}

exit $result
