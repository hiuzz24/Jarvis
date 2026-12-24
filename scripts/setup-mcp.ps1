param(
    [string]$RuntimeDirectory = (Join-Path (Split-Path -Parent $PSScriptRoot) '.local/mcp'),
    [string]$UvPath,
    [string]$BrowserExecutable,
    [switch]$Headless
)
$ErrorActionPreference = 'Stop'
$runtime = [IO.Path]::GetFullPath($RuntimeDirectory)
if (-not $runtime.StartsWith('D:\jarvis\', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'MCP runtime must be beneath D:\jarvis.'
}
$null = New-Item -ItemType Directory -Force -Path $runtime
$oldEnvironment = @{}
foreach ($name in @('npm_config_cache','PLAYWRIGHT_BROWSERS_PATH','UV_CACHE_DIR','UV_PYTHON_INSTALL_DIR','TEMP','TMP')) {
    $oldEnvironment[$name] = [Environment]::GetEnvironmentVariable($name,'Process')
}
try {
    $env:npm_config_cache = Join-Path $runtime 'npm-cache'
    $env:PLAYWRIGHT_BROWSERS_PATH = Join-Path $runtime 'browsers'
    $env:UV_CACHE_DIR = Join-Path $runtime 'uv-cache'
    $env:UV_PYTHON_INSTALL_DIR = Join-Path $runtime 'python'
    $env:TEMP = Join-Path $runtime 'tmp'
    $env:TMP = $env:TEMP
    $null = New-Item -ItemType Directory -Force -Path $env:TEMP
    $node = (Get-Command node.exe -ErrorAction Stop).Source
    $npm = (Get-Command npm.cmd -ErrorAction Stop).Source
    $package = Join-Path $runtime 'package.json'
    $pins = Join-Path $PSScriptRoot 'mcp'
    foreach ($name in @('package.json','package-lock.json')) {
        $sourcePin = Join-Path $pins $name
        $targetPin = Join-Path $runtime $name
        if (Test-Path -LiteralPath $sourcePin) {
            Copy-Item -LiteralPath $sourcePin -Destination $targetPin -Force
        }
    }
    if (-not (Test-Path -LiteralPath $package)) {
        '{"private":true,"dependencies":{"@playwright/mcp":"0.0.87"}}' | Set-Content -LiteralPath $package -Encoding utf8
    }
    $manifest = Get-Content -Raw -LiteralPath $package | ConvertFrom-Json
    if ($manifest.dependencies.'@playwright/mcp' -ne '0.0.87') { throw 'Unexpected MCP package version.' }
    Push-Location -LiteralPath $runtime
    try {
        if (Test-Path -LiteralPath (Join-Path $runtime 'package-lock.json')) {
            & $npm ci --ignore-scripts --no-audit --no-fund
        } else {
            & $npm install --ignore-scripts --no-audit --no-fund
        }
        if ($LASTEXITCODE -ne 0) { throw 'Playwright MCP installation failed.' }
    } finally { Pop-Location }
    if (-not $BrowserExecutable) {
        $brave = Join-Path $env:ProgramFiles 'BraveSoftware/Brave-Browser/Application/brave.exe'
        if (Test-Path -LiteralPath $brave) { $BrowserExecutable = $brave }
    }
    $browserArgs = @($node, (Join-Path $runtime 'node_modules/@playwright/mcp/cli.js'))
    if ($BrowserExecutable) {
        if (-not (Test-Path -LiteralPath $BrowserExecutable -PathType Leaf)) { throw 'Browser executable missing.' }
        $browserArgs += @('--executable-path', [IO.Path]::GetFullPath($BrowserExecutable))
    } else {
        & $node (Join-Path $runtime 'node_modules/playwright/cli.js') install chromium
        if ($LASTEXITCODE -ne 0) { throw 'Chromium installation failed.' }
        $browserArgs += @('--browser','chromium')
    }
    if ($Headless) { $browserArgs += '--headless' }
    $browserArgs += @('--output-dir',(Join-Path $runtime 'browser-output'))
    if (-not $UvPath) {
        $uvCommand = Get-Command uv.exe -ErrorAction SilentlyContinue
        if ($uvCommand) { $UvPath = $uvCommand.Source }
        elseif (Test-Path -LiteralPath 'D:/jarvis/.local/bmad-setup-tools/bin/uv.exe') {
            $UvPath = 'D:/jarvis/.local/bmad-setup-tools/bin/uv.exe'
        }
    }
    if (-not $UvPath -or -not (Test-Path -LiteralPath $UvPath)) { throw 'Supply -UvPath pointing to an installed uv.exe.' }
    $venv = Join-Path $runtime 'fetch-venv'
    if (-not (Test-Path -LiteralPath (Join-Path $venv 'Scripts/python.exe'))) {
        & $UvPath venv --python 3.12 --managed-python $venv
        if ($LASTEXITCODE -ne 0) { throw 'Fetch Python environment creation failed.' }
    }
    $python = Join-Path $venv 'Scripts/python.exe'
    $fetchPins = Join-Path $pins 'requirements.lock'
    if (-not (Test-Path -LiteralPath $fetchPins)) { throw 'Fetch dependency lock missing.' }
    & $UvPath pip install --python $python -r $fetchPins
    if ($LASTEXITCODE -ne 0) { throw 'Fetch MCP installation failed.' }
    $processEnvironment = @{ TEMP=$env:TEMP; TMP=$env:TEMP; PLAYWRIGHT_BROWSERS_PATH=$env:PLAYWRIGHT_BROWSERS_PATH }
    $config = [ordered]@{
        searchEngine = 'bing'
        playwright = @{ enabled=$true; command=$browserArgs; cwd=$runtime; environment=$processEnvironment }
        fetch = @{ enabled=$true; command=@($python,'-m','mcp_server_fetch','--no-readability-js'); cwd=$runtime; environment=$processEnvironment }
    }
    $configPath = Join-Path $runtime 'config.json'
    if (Test-Path -LiteralPath $configPath) {
        $configPath = Join-Path $runtime 'config.generated.json'
    }
    $config | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $configPath -Encoding utf8
    Write-Output "MCP config created at $configPath"
    Write-Output 'Set NEXA_MCP_CONFIG to this path in the candidate Agent process.'
} finally {
    foreach ($name in $oldEnvironment.Keys) { [Environment]::SetEnvironmentVariable($name,$oldEnvironment[$name],'Process') }
}
