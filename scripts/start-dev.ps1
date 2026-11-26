param(
    [switch]$Cloud,
    [string]$QwenEnvFile,
    [switch]$NoBrowser,
    [switch]$Desktop,
    [string]$ChildWindow,
    [string]$ChildScript,
    [string]$ChildLog,
    [string]$InstallJar
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
if ($ChildWindow) {
    $Host.UI.RawUI.WindowTitle = "JARVIS - $ChildWindow"
    $childArgs = @{}
    if ($ChildScript -eq 'start-server.ps1' -and $Cloud) {
        $childArgs['Cloud'] = $true
        if ($QwenEnvFile) { $childArgs['QwenEnvFile'] = $QwenEnvFile }
    }
    if ($InstallJar) { $childArgs['InstallJar'] = $InstallJar }
    try {
        & (Join-Path $PSScriptRoot $ChildScript) @childArgs | ForEach-Object {
            $line = [string]$_
            if ($line -match '((?:NEXA|JARVIS) Desktop Agent started|Agent online\. Heartbeat acknowledged\.|Agent disconnected\.|Started JarvisServerApplication|Application bundle generation complete|Semantic turn .* (?:validation code=|redactedProposal=|AI_REQUEST_CREATED|AI_RESPONSE_RECEIVED).*)') {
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

if ($QwenEnvFile) {
    $file = Get-Item -LiteralPath $QwenEnvFile
    if ($file.PSIsContainer) { throw 'QwenEnvFile must point to a file.' }
    $QwenEnvFile = $file.FullName
    $Cloud = $true
}

$serverUrl = "http://127.0.0.1:$JarvisServerPort"
if (-not $Desktop) {
    $angular = Get-Content -LiteralPath (Join-Path $JarvisRoot 'jarvis-web\angular.json') -Raw | ConvertFrom-Json
    $serve = $angular.projects.'jarvis-web'.architect.serve
    $webPort = if ($serve.options.port) { [int]$serve.options.port } else { 4200 }
    $webUrl = "http://127.0.0.1:$webPort"
}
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

function Test-JarvisWeb {
    try {
        $page = Invoke-WebRequest -Uri $webUrl -UseBasicParsing -TimeoutSec 2
        return $page.StatusCode -eq 200 -and $page.Content -match '<jarvis-root\b' -and (Test-JarvisHealth $webUrl)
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
        if ($QwenEnvFile) { $argList += @('-QwenEnvFile', $QwenEnvFile) }
    }
    if ($InstallPath) { $argList += @('-InstallJar', $InstallPath) }
    Write-Host "Starting $Name in its own PowerShell window..."
    $windowStyle = if ($Desktop) { 'Hidden' } else { 'Normal' }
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

function Start-DevWeb {
    $processes = @(Get-JarvisWebProcess)
    Assert-DevPort $webPort $processes
    if ($processes.Count -gt 1) { throw 'Tim thay nhieu Angular dev server JARVIS.' }
    $child = $null
    if (-not $processes.Count) {
        $child = Start-DevWindow 'Web' 'start-web.ps1'
    }
    Wait-DevReady 'Angular' { Test-JarvisWeb } 120 $child "Kiem tra log Angular tai $runLog."
    Assert-DevPort $webPort @(Get-JarvisWebProcess)
    Write-DevPhase "Web ONLINE - $webUrl"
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
    if (-not $Desktop) {
        $nodeVersion = & node.exe --version
        if ($LASTEXITCODE -ne 0 -or $nodeVersion -notmatch '^v24\.') { throw 'Angular can Node.js 24.' }
        if (-not (Get-Command npm.cmd -ErrorAction SilentlyContinue) -or
            -not (Test-Path -LiteralPath (Join-Path $JarvisRoot 'jarvis-web\node_modules\.bin\ng.cmd'))) {
            throw 'Angular chua co dependencies. Chay npm.cmd ci trong jarvis-web.'
        }
    }
    $stateDir = if ($env:JARVIS_AGENT_STATE_DIR) { $env:JARVIS_AGENT_STATE_DIR } else {
        Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'JARVIS'
    }
    if (-not (Test-Path -LiteralPath (Join-Path $stateDir 'agent-credential.dpapi') -PathType Leaf)) {
        throw 'Windows Agent chua ghep noi. Khoi dong Server, Web va Agent de pairing theo README.'
    }
    $previousCloud = $env:QWEN_ENABLED
    if (-not $Cloud -and -not $previousCloud) {
        $key = @($env:QWEN_API_KEY, [Environment]::GetEnvironmentVariable('QWEN_API_KEY','User'), $env:DASHSCOPE_API_KEY) |
            Where-Object { ([string]$_).Trim() -cmatch '^[!-~]{12,256}$' } | Select-Object -First 1
        if ($key) { $env:QWEN_API_KEY = $key.Trim(); $Cloud = $true }
        $key = $null
    }
    $started = $false
    Assert-DevPort $JarvisServerPort @(Get-JarvisJavaProcess $serverJar)
    if (-not $Desktop) { Assert-DevPort $webPort @(Get-JarvisWebProcess) }
    Start-DevDatabase
    Write-DevPhase 'Database ONLINE.'
    $schema = Get-DevSchema
    Write-DevPhase "Flyway V$schema."
    $release = if (-not $Desktop) { Get-DevRelease $schema }
    if ($release) {
        Write-Host "Phat hien JARVIS $($release.id), Flyway V$($release.migration)."
        Write-Host '[1] Cap nhat va khoi dong    [2] Bo qua    [3] Huy'
        $choice = Read-Host 'Lua chon'
        if ($choice -eq '1') {
            if ($release.format -eq 2) {
                Write-Host "Owner review: $($release.id), V$schema -> V$($release.migration); source + Web + Desktop assets. Acceptance: $($release.acceptance)."
                $confirmation = Read-Host "Type UPDATE $($release.sequence) to approve production; anything else cancels"
                if ($confirmation -cne "UPDATE $($release.sequence)") { Write-DevPhase 'Da huy cap nhat production.'; exit 0 }
                $script:ownerApprovedRelease = $release.id
            }
            Install-DevRelease $release $schema
        } elseif ($choice -eq '2') {
            $release = $null
        } else {
            Write-DevPhase 'Da huy.'
            exit 0
        }
    }
    if (-not $release) {
        Start-DevServer
        Write-DevPhase "Flyway da kiem tra: V$(Get-DevSchema)."
        Start-DevAgent
        if (-not $Desktop) { Start-DevWeb }
    }

    Write-DevPhase "JARVIS - SAN SANG. Nhat ky: $runLog"
    $cloudStatus = if ($Cloud -or $env:QWEN_ENABLED -eq 'true') { 'Da co cau hinh khoi dong' } else { 'Theo cau hinh Server hien tai' }
    Write-Host "Qwen Cloud: $cloudStatus. Kiem tra trang thai provider trong Settings."
    try {
        $voice = Invoke-DevSql "SELECT COALESCE((SELECT v.enabled FROM devices d LEFT JOIN voice_settings v ON v.device_id=d.id WHERE d.revoked_at IS NULL ORDER BY d.last_heartbeat_at DESC NULLS LAST LIMIT 1),false)"
        $voiceStatus = if ($voice -eq 't') { 'Bat' } else { 'Tat' }
        Write-Host "Voice Response: $voiceStatus (thiet bi gui heartbeat gan nhat)."
    } catch { Write-Host 'Voice Response: chua xac minh duoc tuy chon thiet bi.' }
    $browserMarker = Join-Path $runtime 'web-opened.txt'
    if (-not $NoBrowser -and -not $Desktop) {
        $webProcess = Get-JarvisWebProcess | Select-Object -First 1
        if (-not $webProcess) { throw 'Angular process disappeared before browser launch. Retry after checking Web status.' }
        $webHandle = Get-Process -Id $webProcess.ProcessId -ErrorAction Stop
        if (-not $webHandle.StartTime) { throw 'Cannot read Angular process start time for browser session identity.' }
        $webSession = "$webUrl | $($webProcess.ProcessId) | $($webHandle.StartTime.ToUniversalTime().Ticks)"
        $previous = if (Test-Path -LiteralPath $browserMarker) { Get-Content -LiteralPath $browserMarker -Raw }
        if (-not [string]::Equals([string]$previous, $webSession, [StringComparison]::Ordinal)) {
            Start-Process $webUrl
            Set-Content -LiteralPath $browserMarker -Value $webSession
        }
    }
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



