param(
    [switch]$Installer,
    [string]$BuildId = 'nexa-sentient-production-ui'
)

$ErrorActionPreference = 'Stop'
. (Join-Path (Split-Path -Parent $PSScriptRoot) 'scripts\common.ps1')
$desktop = $PSScriptRoot
$frontend = Join-Path $JarvisRoot 'jarvis-web'

# 1. Build shared Angular UI source.
Push-Location $frontend
try {
    & npm.cmd run build
    if ($LASTEXITCODE) { throw 'Angular production build failed.' }
} finally { Pop-Location }

# 2. Validate built assets (CSP safety + NEXA SENTIENT brand + zero legacy CDN references).
$distBrowser = Join-Path $frontend 'dist\jarvis-web\browser'
$indexFile = Join-Path $distBrowser 'index.html'
if (-not (Test-Path -LiteralPath $indexFile -PathType Leaf)) {
    throw "Missing Angular build entrypoint: $indexFile"
}
$indexHtml = Get-Content -LiteralPath $indexFile -Raw -Encoding UTF8
if ($indexHtml -notmatch '<title>NEXA') {
    throw 'Brand validation failed: index.html title does not reference NEXA.'
}
if ($indexHtml -match '\bonload\s*=') {
    throw 'CSP safety violation: inline onload handler found in index.html.'
}
if ($indexHtml -match 'cdn\.tailwindcss\.com|fonts\.googleapis\.com') {
    throw 'CSP / offline policy violation: external CDN URL found in index.html.'
}

# 3. Generate deterministic build-meta.json manifest aligned with release discovery.
$builtAt = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
$indexHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $indexFile).Hash.ToLowerInvariant()
$mainJs = Get-ChildItem -LiteralPath $distBrowser -Filter 'main-*.js' | Select-Object -First 1 -ExpandProperty Name
$stylesCss = Get-ChildItem -LiteralPath $distBrowser -Filter 'styles-*.css' | Select-Object -First 1 -ExpandProperty Name
if (-not $mainJs -or -not $stylesCss) {
    throw 'Missing main-*.js or styles-*.css in dist/jarvis-web/browser.'
}

$meta = [ordered]@{
    application = 'NEXA'
    brand       = 'NEXA'
    version     = '2.0.0-sentient'
    buildId     = $BuildId
    builtAt     = $builtAt
    indexSha256 = $indexHash
    mainJs      = $mainJs
    stylesCss   = $stylesCss
    multiWindow = $true
}
$metaJson = $meta | ConvertTo-Json -Depth 4
[IO.File]::WriteAllText((Join-Path $distBrowser 'build-meta.json'), $metaJson, [Text.UTF8Encoding]::new($false))
Write-Host "Generated build manifest: $BuildId ($mainJs, $stylesCss)"

# 4. Stage validated Angular assets to Tauri staging dir.
$assets = Join-Path $desktop 'angular'
& robocopy.exe $distBrowser $assets /MIR /NFL /NDL /NJH /NJS /NP
if ($LASTEXITCODE -ge 8) { throw 'Could not stage Angular production assets.' }

$jdk = Get-JarvisJdk
$runtime = Join-Path $desktop 'src-tauri\java'
if (-not (Test-Path -LiteralPath (Join-Path $runtime 'bin\java.exe'))) {
    & (Join-Path $jdk 'bin\jlink.exe') --add-modules ALL-MODULE-PATH --strip-debug --no-header-files --no-man-pages --output $runtime
    if ($LASTEXITCODE) { throw 'Could not create Java runtime.' }
}

# 5. Ensure Rust (cargo/rustc) and MSVC x64 toolchain are available in PATH.
if (-not (Get-Command cargo.exe -ErrorAction SilentlyContinue)) {
    $cargoCandidates = @(
        (Join-Path $JarvisRoot '.local\toolchains\cargo\bin\cargo.exe'),
        (Join-Path $env:USERPROFILE '.cargo\bin\cargo.exe')
    )
    $foundCargo = $cargoCandidates | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
    if (-not $foundCargo) {
        throw 'cargo.exe not found in PATH, workspace .local\toolchains\cargo\bin, or %USERPROFILE%\.cargo\bin.'
    }
    $cargoBin = Split-Path -Parent $foundCargo
    $cargoHome = Split-Path -Parent $cargoBin
    $rustupCandidate = Join-Path (Split-Path -Parent $cargoHome) 'rustup'
    if (-not $env:CARGO_HOME) { $env:CARGO_HOME = $cargoHome }
    if (-not $env:RUSTUP_HOME -and (Test-Path -LiteralPath $rustupCandidate -PathType Container)) {
        $env:RUSTUP_HOME = $rustupCandidate
    }
    $env:Path = "$cargoBin;$env:Path"
}

if (-not (Get-Command cl.exe -ErrorAction SilentlyContinue)) {
    $vcvars = 'C:\Program Files (x86)\Microsoft Visual Studio\2022\BuildTools\VC\Auxiliary\Build\vcvars64.bat'
    if (-not (Test-Path -LiteralPath $vcvars -PathType Leaf)) {
        $vcvars = Get-ChildItem 'C:\Program Files (x86)\Microsoft Visual Studio', 'C:\Program Files\Microsoft Visual Studio' `
            -Recurse -Filter 'vcvars64.bat' -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName
    }
    if ($vcvars -and (Test-Path -LiteralPath $vcvars -PathType Leaf)) {
        $envDump = & cmd.exe /c "`"$vcvars`" >nul 2>&1 && set"
        foreach ($entry in $envDump) {
            $eq = $entry.IndexOf('=')
            if ($eq -gt 0) {
                $k = $entry.Substring(0, $eq)
                $v = $entry.Substring($eq + 1)
                [Environment]::SetEnvironmentVariable($k, $v, 'Process')
            }
        }
    }
}

# 6. Build Tauri Desktop binary (and NSIS installer when -Installer is specified).
Push-Location (Join-Path $desktop 'src-tauri')
try {
    if ($Installer) {
        & npx.cmd --yes '@tauri-apps/cli@2.12.4' build --bundles nsis -- --locked
    } else {
        & cargo.exe build --release --locked
    }
    if ($LASTEXITCODE) { throw 'Desktop release build failed.' }
} finally { Pop-Location }

# 7. Keep target\release synced cleanly.
$releaseDir = Join-Path $desktop 'src-tauri\target\release'
if (Test-Path -LiteralPath $releaseDir -PathType Container) {
    & robocopy.exe $assets (Join-Path $releaseDir 'angular') /MIR /NFL /NDL /NJH /NJS /NP
    if ($LASTEXITCODE -ge 8) { throw 'Could not sync Angular assets into target\release\angular.' }
    & robocopy.exe $runtime (Join-Path $releaseDir 'java') /MIR /NFL /NDL /NJH /NJS /NP
    if ($LASTEXITCODE -ge 8) { throw 'Could not sync Java runtime into target\release\java.' }
}

$exePath = Join-Path $releaseDir 'JARVIS.exe'
if (-not (Test-Path -LiteralPath $exePath -PathType Leaf)) {
    throw "Expected Desktop binary not found at $exePath"
}

Write-Host "Built SENTIENT Desktop executable: $exePath (SHA-256 $((Get-FileHash -Algorithm SHA256 -LiteralPath $exePath).Hash))"
