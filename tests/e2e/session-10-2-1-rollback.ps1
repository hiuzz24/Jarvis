param(
    [Parameter(Mandatory)] [string]$V11Jar,
    [Parameter(Mandatory)] [string]$CandidateJar,
    [Parameter(Mandatory)] [string]$EvidenceDirectory
)
$ErrorActionPreference = 'Stop'
$container = 'jarvis-session082-test-postgres-1'
$port = 55440
$serverPort = 18146
$docker = (Get-Command docker.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source
if (-not $docker) {
    $docker = @("$env:ProgramFiles\Docker\Docker\resources\bin\docker.exe",
        "$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe") |
        Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
}
if (-not $docker) { throw 'Docker CLI not found' }
$mapping = & $docker port $container 5432/tcp
if ($LASTEXITCODE -ne 0 -or $mapping -notcontains '127.0.0.1:55440') { throw 'Unexpected test PostgreSQL binding' }
if (-not $env:JARVIS_E2E_DB_PASSWORD) { throw 'Set the isolated database password in the process environment' }
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$tag = [Guid]::NewGuid().ToString('N').Substring(0,12)
$testDatabase = "planner_forward_$tag"
$restoreDatabase = "planner_restore_$tag"
$dump = "/tmp/planner-v11-$tag.dump"
$script:child = $null

function Invoke-TestDocker {
    $output = & $docker @args
    if ($LASTEXITCODE -ne 0) { throw 'Docker test operation failed' }
    $output
}
function Invoke-TestSql([string]$Database, [string]$Sql) {
    Invoke-TestDocker exec $container psql -X -w -v ON_ERROR_STOP=1 -U jarvis -d $Database -At -c $Sql
}
function Stop-TestServer {
    if ($script:child -and -not $script:child.HasExited) {
        $script:child.Kill()
        $script:child.WaitForExit()
    }
    $script:child = $null
}
function Start-TestServer([string]$Jar, [string]$Database, [string]$Label) {
    if (Get-NetTCPConnection -LocalPort $serverPort -State Listen -ErrorAction SilentlyContinue) {
        throw 'Rollback test server port is already in use'
    }
    $env:SPRING_DATASOURCE_URL = "jdbc:postgresql://127.0.0.1:$port/$Database"
    $env:SPRING_DATASOURCE_USERNAME = 'jarvis'
    $env:SPRING_DATASOURCE_PASSWORD = $env:JARVIS_E2E_DB_PASSWORD
    $env:QWEN_ENABLED = 'false'
    $path = (Resolve-Path -LiteralPath $Jar).Path
    $script:child = Start-Process -FilePath $java -ArgumentList @('-jar',('"' + $path + '"'),"--server.port=$serverPort") -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $EvidenceDirectory "$Label.log") -RedirectStandardError (Join-Path $EvidenceDirectory "$Label.err.log")
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    do {
        if ($script:child.HasExited) { throw "Server stopped during $Label" }
        try {
            if ((Invoke-RestMethod "http://127.0.0.1:$serverPort/api/v1/health" -TimeoutSec 2).status -eq 'UP') { return }
        } catch {}
        Start-Sleep -Milliseconds 500
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Server health did not become ready during $Label"
}
function Assert-Flyway([string]$Database,[string]$Expected) {
    $actual = Invoke-TestSql $Database 'SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1'
    if ($actual -ne $Expected) { throw "Unexpected Flyway state $actual" }
}

try {
    Invoke-TestSql postgres "CREATE DATABASE $testDatabase" | Out-Null
    Start-TestServer $V11Jar $testDatabase 'rollback-v11'
    Assert-Flyway $testDatabase '11'
    Invoke-TestSql $testDatabase "CREATE TABLE planner_rollback_probe (value text NOT NULL); INSERT INTO planner_rollback_probe VALUES ('$tag')" | Out-Null
    Stop-TestServer
    Invoke-TestDocker exec $container pg_dump -w -U jarvis -d $testDatabase -Fc -f $dump
    $digest = Invoke-TestDocker exec $container sha256sum $dump
    Start-TestServer $CandidateJar $testDatabase 'rollback-v12'
    Assert-Flyway $testDatabase '12'
    if ((Invoke-TestSql $testDatabase 'SELECT value FROM planner_rollback_probe') -ne $tag) { throw 'Upgrade lost probe data' }
    Stop-TestServer
    Invoke-TestSql postgres "CREATE DATABASE $restoreDatabase" | Out-Null
    Invoke-TestDocker exec $container pg_restore -w --exit-on-error -U jarvis -d $restoreDatabase $dump
    Start-TestServer $V11Jar $restoreDatabase 'rollback-restored-v11'
    Assert-Flyway $restoreDatabase '11'
    if ((Invoke-TestSql $restoreDatabase 'SELECT value FROM planner_rollback_probe') -ne $tag) { throw 'Restore lost probe data' }
    Assert-Flyway $testDatabase '12'
    "ROLLBACK_ISOLATED_PASS v11->v12; restored separate v11 backup; digest=$($digest.Split(' ')[0])"
} finally {
    Stop-TestServer
}
