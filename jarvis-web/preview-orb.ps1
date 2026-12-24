# Run the native debug WebView against in-memory fixtures, never the installed launcher.
$ErrorActionPreference = 'Stop'
$tc = 'D:\jarvis\.local\toolchains'
Push-Location $PSScriptRoot
try {
    $env:NG_CLI_ANALYTICS = 'false'
    $env:NG_BUILD_MAX_WORKERS = '2'
    & .\node_modules\.bin\ng.cmd build --configuration orb-preview
    if ($LASTEXITCODE) { throw 'Orb preview build failed' }

    Set-Location ..\jarvis-desktop\src-tauri
    # The debug host reads only the fixture build. Never bundle the primary Java runtime.
    $env:TAURI_CONFIG = '{"bundle":{"resources":[]}, "build":{"frontendDist":"../../jarvis-web/dist/orb-preview/browser"}}'
    if (Test-Path "$tc\cargo\bin\cargo.exe") {
        $env:CARGO_HOME = "$tc\cargo"
        $env:RUSTUP_HOME = "$tc\rustup"
        $env:Path = "$env:CARGO_HOME\bin;$env:Path"
    }
    $vcvars = "$tc\msvc\VC\Auxiliary\Build\vcvars64.bat"
    if (Test-Path $vcvars) {
        $vars = & cmd.exe /d /c "`"$vcvars`" >nul 2>&1 && set"
        foreach ($entry in $vars) {
            $eq = $entry.IndexOf('=')
            if ($eq -gt 0) {
                [Environment]::SetEnvironmentVariable($entry.Substring(0,$eq), $entry.Substring($eq+1), 'Process')
            }
        }
    }
    $env:CARGO_TARGET_DIR = Join-Path $pwd 'target'
    $env:CARGO_PROFILE_DEV_DEBUG_ASSERTIONS = 'true'
    $env:CARGO_PROFILE_DEV_DEBUG = '0'
    $env:CARGO_BUILD_JOBS = '1'
    $env:CARGO_INCREMENTAL = '0'
    & cargo.exe run --offline --locked --bin JARVIS -- --orb-preview
    if ($LASTEXITCODE) { throw 'Could not run Orb preview' }
} finally { Pop-Location }
