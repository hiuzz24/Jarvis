param([string]$InstallJar)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

function Get-AgentPackageHash([string]$Path) {
    $stream = [IO.File]::OpenRead($Path)
    $sha256 = [Security.Cryptography.SHA256]::Create()
    try {
        [BitConverter]::ToString($sha256.ComputeHash($stream))
    } finally {
        $sha256.Dispose()
        $stream.Dispose()
    }
}

$jar = Join-Path $JarvisRoot 'jarvis-agent\target\jarvis-agent-0.0.1.jar'
$java = Get-JarvisJava
$model = Join-Path $JarvisRoot '.local\wake-models\sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01'
$mutex = [Threading.Mutex]::new($false, 'Local\JARVIS.Agent.Start')
$ownsMutex = $false
try {
    try {
        $ownsMutex = $mutex.WaitOne(0)
    } catch [Threading.AbandonedMutexException] {
        $ownsMutex = $true
    }
    if (-not $ownsMutex) { throw 'An Agent launcher is already running. Use System Tray > Exit and wait for it to stop.' }

    if ($InstallJar) {
        $candidate = Get-Item -LiteralPath $InstallJar
        if ($candidate.PSIsContainer -or $candidate.FullName -eq $jar) {
            throw 'InstallJar must point to a separate Agent JAR.'
        }
        $jarPattern = '(?:^|\s)-jar\s+"?' + [regex]::Escape($jar) + '(?:"|\s|$)'
        $running = Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" |
            Where-Object { $_.CommandLine -match $jarPattern }
        if ($running) { throw 'The installed Agent is still running. Use System Tray > Exit and wait for it to stop.' }

        $entries = & (Join-Path (Split-Path -Parent $java) 'jar.exe') tf $candidate.FullName
        if ($LASTEXITCODE -ne 0 -or 'dev/jarvis/agent/JarvisAgentApplication.class' -notin $entries) {
            throw 'InstallJar is not a readable JARVIS Agent package.'
        }
        $targetDirectory = Split-Path -Parent $jar
        $null = New-Item -ItemType Directory -Path $targetDirectory -Force
        $pending = Join-Path $targetDirectory ([Guid]::NewGuid().ToString('N') + '.pending')
        try {
            Copy-Item -LiteralPath $candidate.FullName -Destination $pending
            if ((Get-AgentPackageHash $candidate.FullName) -ne (Get-AgentPackageHash $pending)) {
                throw 'Agent package checksum changed while copying.'
            }
            if (Test-Path -LiteralPath $jar) {
                $backups = Join-Path $JarvisRoot '.local\agent-backups'
                $null = New-Item -ItemType Directory -Path $backups -Force
                $backup = Join-Path $backups ('jarvis-agent-' + [Guid]::NewGuid().ToString('N') + '.jar')
                try {
                    $unlocked = [IO.File]::Open($jar, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
                    $unlocked.Dispose()
                    [IO.File]::Replace($pending, $jar, $backup)
                } catch {
                    throw 'Could not replace the installed Agent JAR. Check that it has exited and that the file is writable.'
                }
                Write-Host "Previous Agent saved to $backup"
            } else {
                [IO.File]::Move($pending, $jar)
            }
        } finally {
            if (Test-Path -LiteralPath $pending) { Remove-Item -LiteralPath $pending }
        }
    }

    if (-not (Test-Path -LiteralPath $jar)) {
        throw 'Agent JAR missing. Run mvnw.cmd clean verify from the project root.'
    }
    $cloudSecrets = @{}
    $previousMcpConfiguration = [Environment]::GetEnvironmentVariable('NEXA_MCP_CONFIG', 'Process')
    try {
        $mcpConfiguration = Join-Path $JarvisRoot '.local/mcp/config.json'
        if (-not $previousMcpConfiguration -and (Test-Path -LiteralPath $mcpConfiguration -PathType Leaf)) {
            $env:NEXA_MCP_CONFIG = $mcpConfiguration
        }
        foreach ($name in @('DEEPSEEK_API_KEY', 'QWEN_API_KEY', 'QWEN_TTS_API_KEY', 'DASHSCOPE_API_KEY', 'OPENROUTER_API_KEY', 'GROQ_API_KEY', 'GEMINI_API_KEY', 'GOOGLE_API_KEY')) {
            $cloudSecrets[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
            [Environment]::SetEnvironmentVariable($name, $null, 'Process')
        }
        $captureLibrary = Join-Path $JarvisRoot 'jarvis-agent/native-capture/bin/nexa_dxgi_capture.dll'
        $captureArgs = @()
        if (Test-Path -LiteralPath $captureLibrary -PathType Leaf) {
            if ((Get-AgentPackageHash $captureLibrary).Replace('-','').ToLowerInvariant() -ne 'a2dcd549649e2b078eba116e325bc41e8fead1a8a832979765ec95b7a161413a') { throw 'Native capture library hash mismatch.' }
            $captureArgs += "-Dnexa.capture.dxgi.library=$captureLibrary"
        }
        & $java @captureArgs "-Djarvis.agent.port=$JarvisServerPort" "-Djarvis.wake.model=$model" -jar $jar
        $result = $LASTEXITCODE
    } finally {
        [Environment]::SetEnvironmentVariable('NEXA_MCP_CONFIG', $previousMcpConfiguration, 'Process')
        foreach ($name in $cloudSecrets.Keys) {
            [Environment]::SetEnvironmentVariable($name, $cloudSecrets[$name], 'Process')
        }
    }
} finally {
    if ($ownsMutex) { $mutex.ReleaseMutex() }
    $mutex.Dispose()
}
exit $result
