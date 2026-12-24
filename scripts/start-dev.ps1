param(
    [switch]$Cloud,
    [switch]$NoBrowser,
    [switch]$Desktop,
    [string]$ChildWindow,
    [string]$ChildScript,
    [string]$ChildLog,
    [string]$InstallJar
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
# Desktop-only: legacy switches remain accepted for the native launcher.
$Desktop = $true
if ($ChildWindow) {
    $Host.UI.RawUI.WindowTitle = "JARVIS - $ChildWindow"
    $childArgs = @{}
    if ($ChildScript -eq 'start-server.ps1' -and $Cloud) {
        $childArgs['Cloud'] = $true
    }
    if ($InstallJar) { $childArgs['InstallJar'] = $InstallJar }
    try {
        & (Join-Path $PSScriptRoot $ChildScript) @childArgs | ForEach-Object {
            $line = [string]$_
            if ($line -match '((?:NEXA|JARVIS) Desktop Agent started|Agent online\. Heartbeat acknowledged\.|Agent disconnected\.|Server log: [^\r\n]+|Started JarvisServerApplication|Application bundle generation complete|Semantic turn .* (?:validation code=|redactedProposal=|AI_REQUEST_CREATED|AI_RESPONSE_RECEIVED).*)') {
                Add-Content -LiteralPath $ChildLog -Value $Matches[1].Trim() -Encoding UTF8
            }
            Write-Host $line
        }
    } catch {
        if ($ChildLog) { Add-Content -LiteralPath $ChildLog -Value "$ChildWindow failed. See the component window." -Encoding UTF8 }
        throw
    }
    exit $LASTEXITCODE
}
. (Join-Path $PSScriptRoot 'common.ps1')


$serverUrl = "http://127.0.0.1:$JarvisServerPort"
$powerShell = Join-Path $PSHOME 'powershell.exe'
if ($PSVersionTable.PSEdition -eq 'Core') { $powerShell = Join-Path $PSHOME 'pwsh.exe' }

function Test-JarvisHealth([string]$Url) {
    try {
        $health = Invoke-RestMethod -Uri "$Url/api/v1/health" -TimeoutSec 2
        return $health.application -eq 'JARVIS' -and $health.status -eq 'UP'
    } catch {
        return $false
    }
}

function Get-JarvisJavaProcess([string]$Jar) {
    $jarPath = [regex]::Escape((Join-Path $JarvisRoot $Jar))
    Get-CimInstance Win32_Process -Filter "Name = 'java.exe' OR Name = 'javaw.exe'" |
        Where-Object { $_.CommandLine -match ('(?:^|\s)-jar\s+"?' + $jarPath + '(?:"|\s|$)') }
}

function Get-JarvisWebProcess {
    $nodeModules = [regex]::Escape((Join-Path $JarvisRoot 'jarvis-web\node_modules'))
    # npm's Windows shim can retain ".bin\.." in the Angular CLI path.
    $serve = $nodeModules + '\\+(?:\.bin\\+\.\.\\+)?@angular\\cli\\bin\\ng\.js"?\s+serve(?:\s|$)'
    Get-CimInstance Win32_Process -Filter "Name = 'node.exe'" |
        Where-Object { $_.CommandLine -match $serve }
}

function Start-DevWindow([string]$Name, [string]$Script, [string]$InstallPath) {
    $argList = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $PSCommandPath, '-ChildWindow', $Name, '-ChildScript', $Script, '-ChildLog', $runLog)
    if ($Script -eq 'start-server.ps1' -and $Cloud) {
        $argList += '-Cloud'
    }
    if ($InstallPath) { $argList += @('-InstallJar', $InstallPath) }
    Write-Host "Starting $Name in its own PowerShell window..."
    $windowStyle = 'Hidden'
    Start-Process -FilePath $powerShell -ArgumentList $argList `
        -WorkingDirectory $JarvisRoot -WindowStyle $windowStyle -PassThru
}

function Wait-DevReady([string]$Name, [scriptblock]$Probe, [int]$Seconds, [Diagnostics.Process]$Child,
        [string]$FailureHint) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    do {
        if ($Child -and $Child.HasExited) {
            throw "$Name exited with code $($Child.ExitCode). $FailureHint"
        }
        if (& $Probe) { return }
        Start-Sleep -Milliseconds 500
    } while ($timer.Elapsed.TotalSeconds -lt $Seconds)
    throw "$Name did not become ready within $Seconds seconds. $FailureHint"
}


. (Join-Path $PSScriptRoot 'dev-runtime.ps1')
. (Join-Path $PSScriptRoot 'dev-update.ps1')

function Start-DevServer {
    $processes = @(Get-JarvisJavaProcess $serverJar)
    Assert-DevPort $JarvisServerPort $processes
    if ($processes.Count -gt 1) { throw 'Tim thay nhieu Server JARVIS. Kiem tra cac cua so Server.' }
    $child = $null
    if (-not $processes.Count) {
        $child = Start-DevWindow 'Server' 'start-server.ps1'
    }
    Wait-DevReady 'Spring Boot' {
        $matches = @(Get-JarvisJavaProcess $serverJar | Select-Object -ExpandProperty ProcessId)
        (@(Get-DevListenerIds $JarvisServerPort | Where-Object { $_ -in $matches }).Count -gt 0) -and
            (Test-JarvisHealth $serverUrl) -and (Test-DevDatabaseHealth)
    } 75 $child "Kiem tra log Server tai $runLog."
    Write-DevPhase 'Server ONLINE.'
}

function Start-DevAgent([string]$InstallPath) {
    $script:agentHeartbeatBaseline = $null
    $processes = @(Get-JarvisJavaProcess $agentJar)
    if ($processes.Count -gt 1) { throw 'Tim thay nhieu Windows Agent JARVIS.' }
    $child = $null
    if (-not $processes.Count) {
        $child = Start-DevWindow 'Agent' 'start-agent.ps1' $InstallPath
    }
    Wait-DevReady 'Windows Agent' {
        $process = Get-JarvisJavaProcess $agentJar | Select-Object -First 1
        Test-DevAgentOnline $process.ProcessId
    } 45 $child "Kiem tra pairing va log Agent tai $runLog."
    Write-DevPhase 'Windows Agent ONLINE.'
}

function Test-DevDatabaseHealth {
    try {
        $health = Invoke-RestMethod -Uri "$serverUrl/api/v1/actuator/health/db" -TimeoutSec 2
        $health.status -eq 'UP'
    } catch { $false }
}

$timer = [Diagnostics.Stopwatch]::StartNew()
$mutexId = [BitConverter]::ToString([Security.Cryptography.SHA256]::Create().ComputeHash(
    [Text.Encoding]::UTF8.GetBytes($JarvisRoot.ToLowerInvariant()))).Replace('-','')
$mutex = [Threading.Mutex]::new($false, "Local\JARVIS.StartDev.$mutexId")
$ownsMutex = $false
try {
    try { $ownsMutex = $mutex.WaitOne(0) } catch [Threading.AbandonedMutexException] { $ownsMutex = $true }
    if (-not $ownsMutex) { throw 'Mot lenh JARVIS khac dang chay. Thu lai sau khi lenh do hoan tat.' }

    Set-Location -LiteralPath $JarvisRoot
    $runtime = Join-Path $JarvisRoot '.local\runtime'
    $null = New-Item -ItemType Directory -Force -Path $runtime
    $runLog = Join-Path $runtime ('launcher-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '.log')
    Get-ChildItem -LiteralPath $runtime -File -Filter 'launcher-*.log' | Sort-Object Name -Descending |
        Select-Object -Skip 19 | Remove-Item
    $activeReleasePath = Join-Path $runtime 'active-release.json'
    $pendingUpdate = Join-Path $runtime 'update-pending.txt'
    if (Test-Path -LiteralPath $pendingUpdate) {
        throw "Lan cap nhat truoc dang do. Xem $pendingUpdate va bao cao Session 08.2 de khoi phuc."
    }

    $serverJar = 'jarvis-server\target\jarvis-server-0.0.1.jar'
    $agentJar = 'jarvis-agent\target\jarvis-agent-0.0.1.jar'
    $serverPath = Join-Path $JarvisRoot $serverJar
    $agentPath = Join-Path $JarvisRoot $agentJar
    foreach ($jar in @($serverPath,$agentPath)) {
        if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) { throw "Thieu JAR: $jar. Khoi phuc artifact da build." }
    }
    $null = Get-JarvisJava
    $stateDir = if ($env:JARVIS_AGENT_STATE_DIR) { $env:JARVIS_AGENT_STATE_DIR } else {
        Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'JARVIS'
    }
    if (-not (Test-Path -LiteralPath (Join-Path $stateDir 'agent-credential.dpapi') -PathType Leaf)) {
        throw 'Windows Agent chua ghep noi. Mo NEXA Desktop de pairing theo README.'
    }
    $started = $false
    Assert-DevPort $JarvisServerPort @(Get-JarvisJavaProcess $serverJar)
    Start-DevDatabase
    Write-DevPhase 'Database ONLINE.'
    $schema = Get-DevSchema
    Write-DevPhase "Flyway V$schema."
    # Updates remain explicit through the guarded release tooling.
    Start-DevServer
    Write-DevPhase "Flyway da kiem tra: V$(Get-DevSchema)."
    Start-DevAgent

    Write-DevPhase "JARVIS - SAN SANG. Nhat ky: $runLog"
    Write-Host "DeepSeek: kiem tra trang thai provider trong Settings. Groq chi dung speech-to-text."
    try {
        $voice = Invoke-DevSql "SELECT COALESCE((SELECT v.enabled FROM devices d LEFT JOIN voice_settings v ON v.device_id=d.id WHERE d.revoked_at IS NULL ORDER BY d.last_heartbeat_at DESC NULLS LAST LIMIT 1),false)"
        $voiceStatus = if ($voice -eq 't') { 'Bat' } else { 'Tat' }
        Write-Host "Voice Response: $voiceStatus (thiet bi gui heartbeat gan nhat)."
    } catch { Write-Host 'Voice Response: chua xac minh duoc tuy chon thiet bi.' }
} catch {
    $message = $_.Exception.Message
    if ($runLog) {
        Write-DevPhase "LOI: $message"
        if ($_.ScriptStackTrace) {
            Add-Content -LiteralPath $runLog -Value ("Script: {0}; line: {1}; stack: {2}" -f $_.InvocationInfo.ScriptName, $_.InvocationInfo.ScriptLineNumber, $_.ScriptStackTrace) -Encoding UTF8
        }
    } else { Write-Host "LOI: $message" }
    exit 1
} finally {
    if ($ownsMutex) { $mutex.ReleaseMutex() }
    $mutex.Dispose()
}



