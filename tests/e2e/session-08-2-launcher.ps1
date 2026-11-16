# Run in the isolated launcher checkout after session-08-2-launcher.cjs has paired its Agent.
param([Parameter(Mandatory)][string]$NewArtifacts)
$ErrorActionPreference = 'Stop'
if ($env:COMPOSE_PROJECT_NAME -ne 'jarvis-session082-launcher' -or $env:POSTGRES_PORT -ne '55441' -or
    $env:JARVIS_E2E_SERVER_PORT -ne '18095' -or $env:JARVIS_E2E_WEB_PORT -ne '14215') { throw 'Isolated environment required.' }
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
if ($root -eq 'D:\jarvis' -or -not $env:JARVIS_AGENT_STATE_DIR.StartsWith("$root\.local\")) { throw 'Isolated checkout required.' }
Set-Location -LiteralPath $root
$env:JARVIS_BROWSER_ORIGINS = 'http://127.0.0.1:18095,http://127.0.0.1:14215'
$runtime = Join-Path $root '.local\runtime'
$docker = Join-Path $env:LOCALAPPDATA 'Programs\DockerDesktop\resources\bin\docker.exe'
$container = 'jarvis-session082-launcher-postgres-1'
$agent = Join-Path $root 'jarvis-agent\target\jarvis-agent-0.0.1.jar'
$server = Join-Path $root 'jarvis-server\target\jarvis-server-0.0.1.jar'
$releaseDir = Join-Path $root '.local\session-08-2'
$beforeServer = (Get-FileHash -LiteralPath $server).Hash
$beforeAgent = (Get-FileHash -LiteralPath $agent).Hash
$beforeCredential = (Get-FileHash -LiteralPath (Join-Path $env:JARVIS_AGENT_STATE_DIR 'agent-credential.dpapi')).Hash
function Run-Launcher([string]$Label, [string]$Choice, [int]$Expected) {
    Write-Host "TEST $Label"
    $output = if ($Choice) { $Choice | & .\jarvis.cmd -NoBrowser } else { & .\jarvis.cmd -NoBrowser }
    $code = $LASTEXITCODE
    $output | Write-Host
    if ($code -ne $Expected) { throw "$Label returned $code, expected $Expected." }
    ($output | ForEach-Object { [string]$_ }) -join "`n"
}
function Get-ProjectPids {
    $escaped = [regex]::Escape($root)
    @(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='node.exe'" |
        Where-Object { $_.CommandLine -match $escaped } | Select-Object -ExpandProperty ProcessId | Sort-Object) -join ','
}
$release = @{
    format=1; id='session-08-2'; sequence=802; minimumMigration=9; migration=10; protocol='browser_modes_v10'
    serverArtifact='jarvis-server-0.0.1.jar'; agentArtifact='jarvis-agent-0.0.1.jar'
    serverSha256='0' * 64; agentSha256='0' * 64
}
try {
    & $docker stop $container | Out-Null
    if ($LASTEXITCODE) { throw 'Test database did not stop.' }
    if (Test-Path -LiteralPath (Join-Path $releaseDir 'release.json')) {
        Remove-Item -LiteralPath (Join-Path $releaseDir 'release.json')
    }
    $log = Run-Launcher 'cold' '' 0
    if ($log -notmatch 'Windows Agent ONLINE' -or $log -notmatch 'Flyway V9') { throw 'Cold startup not ready.' }
    $pids = Get-ProjectPids
    $null = Run-Launcher 'warm' '' 0
    if ($pids -ne (Get-ProjectPids)) { throw 'Warm invocation changed the PIDs.' }

    $null = New-Item -ItemType Directory -Force -Path $releaseDir
    foreach ($name in $release.serverArtifact,$release.agentArtifact) {
        Copy-Item -LiteralPath (Join-Path $NewArtifacts $name) -Destination $releaseDir
    }
    $manifest = Join-Path $releaseDir 'release.json'
    $release | ConvertTo-Json | Set-Content -LiteralPath $manifest -Encoding UTF8
    $log = Run-Launcher 'invalid hashes' '' 0
    if ($log -notmatch 'manifest hoac artifact khong hop le') { throw 'Invalid staged hash was not rejected.' }
    $release.serverSha256 = (Get-FileHash -LiteralPath (Join-Path $releaseDir $release.serverArtifact)).Hash
    $release.agentSha256 = (Get-FileHash -LiteralPath (Join-Path $releaseDir $release.agentArtifact)).Hash
    $release | ConvertTo-Json | Set-Content -LiteralPath $manifest -Encoding UTF8
    $log = Run-Launcher 'cancel' '3' 0
    if ($log -notmatch 'Da huy' -or $log -match 'SAN SANG') { throw 'Cancel continued startup.' }
    $null = Run-Launcher 'skip' '2' 0
    if ($pids -ne (Get-ProjectPids) -or $beforeServer -ne (Get-FileHash -LiteralPath $server).Hash -or
        $beforeAgent -ne (Get-FileHash -LiteralPath $agent).Hash) { throw 'Cancel or skip changed active artifacts.' }
    $log = Run-Launcher 'approved update' '1' 0
    if ($log.IndexOf('Server ONLINE') -gt $log.IndexOf('Windows Agent ONLINE') -or
        $log -notmatch 'Cap nhat session-08-2 thanh cong') { throw 'Server/Agent ordering or success missing.' }
    if ((Get-FileHash -LiteralPath $server).Hash -ne $release.serverSha256 -or
        (Get-FileHash -LiteralPath $agent).Hash -ne $release.agentSha256 -or
        (Get-FileHash -LiteralPath (Join-Path $env:JARVIS_AGENT_STATE_DIR 'agent-credential.dpapi')).Hash -ne $beforeCredential) {
        throw 'Active artifacts or pairing incorrect after update.'
    }
    $backup = Get-ChildItem -LiteralPath $runtime -Directory -Filter 'backup-*' | Select-Object -First 1
    if (-not $backup -or -not (Test-Path -LiteralPath (Join-Path $backup.FullName 'jarvis.dump'))) { throw 'Missing backup.' }
    $pids = Get-ProjectPids
    $log = Run-Launcher 'post-update warm' '' 0
    if ($pids -ne (Get-ProjectPids) -or $log -notmatch 'Flyway V10' -or $log -match 'Phat hien JARVIS session') {
        throw 'Update repeated or V10 missing.'
    }
    Write-Host 'LAUNCHER_MATRIX_PASS'
} finally {
    $escaped = [regex]::Escape($root)
    Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='node.exe'" |
        Where-Object { $_.CommandLine -match $escaped -and $_.ProcessId -ne $PID } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -ErrorAction SilentlyContinue }
}

