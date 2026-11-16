# Dot-sourced by start-dev.ps1. Only the configured local Compose database is managed.
function Invoke-DevSql([string]$Sql) {
    $rows = $Sql | & $docker exec -i $dbContainer psql -X -w -v ON_ERROR_STOP=1 -d jarvis -U $dbUser -At 2>$null
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL: truy van kiem tra that bai.' }
    $rows
}

# Docker may write stderr even during a recoverable cold start in Windows PowerShell.
function Get-DevDockerVersion {
    $ErrorActionPreference = 'Continue'
    $version = & $docker info --format '{{.ServerVersion}}' 2>$null
    if ($LASTEXITCODE -eq 0 -and $version) { $version }
}

function Start-DevDatabase {
    Import-JarvisDatabaseEnvironment
    $overrides = @(Get-ChildItem Env: | Where-Object {
        $_.Value -and $_.Name -match '^(SPRING_(DATASOURCE|FLYWAY|CONFIG|PROFILES)_|SPRING_APPLICATION_JSON$|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$)'
    })
    if ($overrides.Count) {
        throw 'Cau hinh Spring/JVM tuy chinh co the tro sang database khac. Kiem tra bien moi truong truoc khi dung launcher.'
    }
    if ($env:POSTGRES_HOST -and $env:POSTGRES_HOST -notin @('127.0.0.1','localhost')) {
        throw 'Launcher chi quan ly PostgreSQL Compose cuc bo. Kiem tra POSTGRES_HOST.'
    }
    $port = if ($env:POSTGRES_PORT) { [int]$env:POSTGRES_PORT } else { 5432 }
    if ($port -lt 1 -or $port -gt 65535) { throw 'POSTGRES_PORT khong hop le.' }
    $command = Get-Command docker.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    $script:docker = $command.Source
    if (-not $docker) {
        $script:docker = @("$env:ProgramFiles\Docker\Docker\resources\bin\docker.exe",
            "$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe") |
            Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
    }
    if (-not $docker) { throw 'Khong tim thay Docker CLI. Cai Docker Desktop hoac cap nhat PATH.' }
    $script:dbUser = if ($env:POSTGRES_USER) { $env:POSTGRES_USER } else { 'jarvis' }
    $engine = Get-DevDockerVersion
    if (-not $engine) {
        $desktop = @("$env:ProgramFiles\Docker\Docker\Docker Desktop.exe",
            "$env:LOCALAPPDATA\Programs\DockerDesktop\Docker Desktop.exe") |
            Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
        if (-not $desktop) { throw 'Docker Engine chua san sang. Mo Docker Desktop va thu lai.' }
        Start-Process -FilePath $desktop -WindowStyle Hidden
        Wait-DevReady 'Docker Engine' {
            [bool](Get-DevDockerVersion)
        } 90 $null 'Kiem tra Docker Desktop.'
    }
    $projectFile = Join-Path $JarvisRoot 'infra\docker-compose.yml'
    $ids = @(& $docker compose -f $projectFile ps -a -q postgres 2>$null | Where-Object { $_ -match '^[0-9a-f]{12,64}$' })
    if ($LASTEXITCODE -ne 0 -or $ids.Count -ne 1) {
        throw 'Khong tim thay container PostgreSQL hien co. Kiem tra Docker context va infra\.env.'
    }
    $script:dbContainer = $ids[0]
    $bindings = & $docker inspect --format '{{json .HostConfig.PortBindings}}' $dbContainer
    if ($LASTEXITCODE -ne 0) { throw 'Khong doc duoc cau hinh container PostgreSQL.' }
    $mapping = ($bindings | ConvertFrom-Json).'5432/tcp'
    if (-not ($mapping | Where-Object { $_.HostPort -eq "$port" -and $_.HostIp -eq '127.0.0.1' })) {
        throw 'Cong PostgreSQL khac cau hinh container hien co. Kiem tra POSTGRES_PORT.'
    }
    $state = & $docker inspect --format '{{.State.Status}}' $dbContainer
    if ($LASTEXITCODE -ne 0) { throw 'Khong doc duoc trang thai PostgreSQL.' }
    if ($state -ne 'running') {
        $oldPath = $env:Path
        try {
            $env:Path = "$(Split-Path -Parent $docker);$oldPath"
            & $powerShell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'start-db.ps1') -ExistingOnly
            if ($LASTEXITCODE -ne 0) { throw 'Khoi dong lai PostgreSQL that bai.' }
        } finally { $env:Path = $oldPath }
    }
    Wait-DevReady 'PostgreSQL' {
        try { (Invoke-DevSql 'SELECT 1') -eq '1' } catch { $false }
    } 60 $null 'Kiem tra container va infra\.env.'
}

function Get-DevSchema {
    $history = @(Invoke-DevSql "SELECT version || ':' || success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank")
    if (-not $history -or @($history | Where-Object { $_ -notmatch '^\d+:true$' }).Count) {
        throw 'Flyway: lich su migration khong hop le. Kiem tra database truoc khi tiep tuc.'
    }
    [int]($history[-1] -split ':')[0]
}

function Test-DevAgentOnline([int]$AgentPid) {
    if (-not $AgentPid) { return $false }
    $socket = Get-NetTCPConnection -State Established -OwningProcess $AgentPid -RemoteAddress 127.0.0.1 -RemotePort $JarvisServerPort -ErrorAction SilentlyContinue
    if (-not $socket) { $script:agentHeartbeatBaseline = $null; return $false }
    try {
        # A fresh heartbeat from the authenticated loopback Agent must advance after its socket is observed.
        $heartbeat = Invoke-DevSql "SELECT COALESCE(EXTRACT(EPOCH FROM max(last_heartbeat_at)),0) FROM devices WHERE revoked_at IS NULL"
        if ($null -eq $script:agentHeartbeatBaseline) { $script:agentHeartbeatBaseline = $heartbeat; return $false }
        [decimal]$heartbeat -gt [decimal]$script:agentHeartbeatBaseline
    } catch { $false }
}

function Get-DevListenerIds([int]$Port) {
    Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue |
        Select-Object -ExpandProperty OwningProcess -Unique
}

function Assert-DevPort([int]$Port, $Processes) {
    $pids = @($Processes | ForEach-Object ProcessId)
    foreach ($owner in @(Get-DevListenerIds $Port)) {
        if ($owner -notin $pids) { throw "Cong $Port dang duoc PID $owner su dung. Hay kiem tra cau hinh cong." }
    }
}

function Write-DevPhase([string]$Status) {
    $message = '[{0:N1}s] {1}' -f $timer.Elapsed.TotalSeconds, $Status
    Write-Host $message
    Add-Content -LiteralPath $runLog -Value $message -Encoding UTF8
}



