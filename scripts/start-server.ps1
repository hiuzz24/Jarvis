param([switch]$Cloud)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')
$jar = Join-Path $JarvisRoot 'jarvis-server\target\jarvis-server-0.0.1.jar'
if (-not (Test-Path -LiteralPath $jar)) { throw 'Server JAR missing. Build the server first.' }
Import-JarvisDatabaseEnvironment
$logDirectory = Join-Path $JarvisRoot '.local\runtime'
$campaignFile = Join-Path $JarvisRoot '.local/runtime/deepseek-campaign-budget.json'
if (Test-Path -LiteralPath $campaignFile -PathType Leaf) {
    $campaign = Get-Content -Raw -LiteralPath $campaignFile | ConvertFrom-Json
    $ledger = [IO.Path]::GetFullPath([string]$campaign.ledger)
    $allowedRoot = [IO.Path]::GetFullPath($JarvisRoot).TrimEnd('\') + '\'
    if (-not $ledger.StartsWith($allowedRoot,[StringComparison]::OrdinalIgnoreCase) -or -not (Test-Path -LiteralPath $ledger -PathType Leaf) -or [int]$campaign.cap -le [int]$campaign.baseline) { throw 'Invalid campaign budget; refusing cloud-enabled startup.' }
    $env:NEXA_DEEPSEEK_CAMPAIGN_LEDGER = $ledger
    $env:NEXA_DEEPSEEK_CAMPAIGN_BASELINE = [string]$campaign.baseline
    $env:NEXA_DEEPSEEK_CAMPAIGN_CAP = [string]$campaign.cap
}

$null = [IO.Directory]::CreateDirectory($logDirectory)
$serverLog = Join-Path $logDirectory ('server-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '.log')
function Write-ServerLine([string]$Line) {
    foreach ($name in @('POSTGRES_PASSWORD','DEEPSEEK_API_KEY','GROQ_API_KEY')) {
        $secretValue = [Environment]::GetEnvironmentVariable($name,'Process')
        if ($secretValue) { $Line = $Line.Replace($secretValue,'<REDACTED>') }
    }
    $Line = $Line -replace '(?:sk-(?:or-v1-)?[A-Za-z0-9_.-]{12,}|gsk_[A-Za-z0-9]{16,})','<REDACTED>'
    [IO.File]::AppendAllText($serverLog,$Line + [Environment]::NewLine,[Text.UTF8Encoding]::new($false))
    Write-Output $Line
}
Write-Output ('Server log: ' + $serverLog)

$previous = @{}
try {
    Import-Module (Join-Path $PSHOME 'Modules\Microsoft.PowerShell.Security\Microsoft.PowerShell.Security.psd1') -ErrorAction Stop
    foreach ($entry in @(@('DEEPSEEK_API_KEY','deepseek-key.dpapi'), @('GROQ_API_KEY','groq-key.dpapi'))) {
        $name = $entry[0]
        $previous[$name] = [Environment]::GetEnvironmentVariable($name,'Process')
        $value = $previous[$name]
        $path = Join-Path $JarvisRoot ('.local\secrets\' + $entry[1])
        if ([string]::IsNullOrWhiteSpace($value) -and (Test-Path -LiteralPath $path)) {
            $secret = [IO.File]::ReadAllText($path).Trim() | ConvertTo-SecureString
            try { $value = [Net.NetworkCredential]::new('', $secret).Password } finally { $secret.Dispose() }
        }
        if ([string]::IsNullOrWhiteSpace($value)) { $value = [Environment]::GetEnvironmentVariable($name,'User') }
        [Environment]::SetEnvironmentVariable($name,([string]$value).Trim(),'Process')
        $value = $null
    }
    if ($Cloud -and [string]::IsNullOrWhiteSpace($env:DEEPSEEK_API_KEY)) { throw 'DeepSeek credential missing. Configure DEEPSEEK_API_KEY or the local DPAPI file.' }
    $nativeErrorPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        & (Get-JarvisJava) -jar $jar "--server.port=$JarvisServerPort" 2>&1 | ForEach-Object { Write-ServerLine ([string]$_) }
        $serverExitCode = $LASTEXITCODE
    } finally { $ErrorActionPreference = $nativeErrorPreference }
} catch {
    Write-ServerLine ('Startup failure: ' + $_.Exception.GetType().Name + ': ' + $_.Exception.Message)
    Write-ServerLine $_.ScriptStackTrace
    throw ('Server startup failed. See sanitized log: ' + $serverLog)
} finally {
    foreach ($name in $previous.Keys) { [Environment]::SetEnvironmentVariable($name,$previous[$name],'Process') }
}
exit $serverExitCode
