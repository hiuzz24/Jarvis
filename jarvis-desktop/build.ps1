param([switch]$Installer)

$ErrorActionPreference = 'Stop'
. (Join-Path (Split-Path -Parent $PSScriptRoot) 'scripts\common.ps1')
$desktop = $PSScriptRoot
$frontend = Join-Path $JarvisRoot 'jarvis-web'
Push-Location $frontend
try {
    & npm.cmd run build
    if ($LASTEXITCODE) { throw 'Angular production build failed.' }
} finally { Pop-Location }

$assets = Join-Path $desktop 'angular'
& robocopy.exe (Join-Path $frontend 'dist\jarvis-web\browser') $assets /MIR /NFL /NDL /NJH /NJS /NP
if ($LASTEXITCODE -ge 8) { throw 'Could not stage Angular production assets.' }

$jdk = Get-JarvisJdk
$runtime = Join-Path $desktop 'src-tauri\java'
if (-not (Test-Path -LiteralPath (Join-Path $runtime 'bin\java.exe'))) {
    & (Join-Path $jdk 'bin\jlink.exe') --add-modules ALL-MODULE-PATH --strip-debug --no-header-files --no-man-pages --output $runtime
    if ($LASTEXITCODE) { throw 'Could not create Java runtime.' }
}
Push-Location (Join-Path $desktop 'src-tauri')
try {
    if ($Installer) {
        & npx.cmd --yes '@tauri-apps/cli@2.12.4' build --bundles nsis -- --locked
    } else {
        & cargo.exe build --release --locked
    }
    if ($LASTEXITCODE) { throw 'Desktop release build failed.' }
} finally { Pop-Location }

