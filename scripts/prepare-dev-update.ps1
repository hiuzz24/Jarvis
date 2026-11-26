param(
    [string]$Root = (Split-Path -Parent $PSScriptRoot),
    [string]$Candidate = 'session-10-2-7-gemini-auto-fallback'
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$Root = (Resolve-Path -LiteralPath $Root).Path.TrimEnd('\')
. (Join-Path $Root 'scripts/common.ps1')
. (Join-Path $Root 'scripts/dev-runtime.ps1')
. (Join-Path $PSScriptRoot 'dev-update.ps1')
$JarvisRoot = $Root
$runtime = Join-Path $Root '.local/runtime'
$activeReleasePath = Join-Path $runtime 'active-release.json'
$serverPath = Join-Path $Root 'jarvis-server/target/jarvis-server-0.0.1.jar'
$agentPath = Join-Path $Root 'jarvis-agent/target/jarvis-agent-0.0.1.jar'
Import-JarvisDatabaseEnvironment
$dockerCommand = Get-Command docker.exe -ErrorAction SilentlyContinue
$docker = if ($dockerCommand) { $dockerCommand.Source } else { Join-Path $env:ProgramFiles 'Docker/Docker/resources/bin/docker.exe' }
if (-not (Test-Path -LiteralPath $docker -PathType Leaf)) { throw 'Docker CLI not found; no backup prepared.' }
$dbUser = if ($env:POSTGRES_USER) { $env:POSTGRES_USER } else { 'jarvis' }
$ids = @(& $docker compose -f (Join-Path $Root 'infra/docker-compose.yml') ps -q postgres)
if ($LASTEXITCODE -ne 0 -or $ids.Count -ne 1) { throw 'Exactly one running workspace PostgreSQL container is required.' }
$dbContainer = $ids[0]
$schema = Get-DevSchema
$directory = Get-DevBundlePath (Join-Path $Root '.local') $Candidate
$release = Get-Content -LiteralPath (Join-Path $directory 'release.json') -Raw | ConvertFrom-Json
$release | Add-Member -NotePropertyName directory -NotePropertyValue $directory
Assert-DevReleaseManifest $release $directory $schema
$null = Assert-DevSourcePatch $release
$active = Get-Content -LiteralPath $activeReleasePath -Raw | ConvertFrom-Json
Assert-DevReleaseHash $Root 'jarvis-server/target/jarvis-server-0.0.1.jar' $active.serverSha256
Assert-DevReleaseHash $Root 'jarvis-agent/target/jarvis-agent-0.0.1.jar' $active.agentSha256
if ($active.migration -ne $schema) { throw 'Active manifest and database schema differ; stop and investigate.' }
$backup = Join-Path $runtime ('prepared-backup-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
Backup-DevRelease $backup
Backup-DevBundle $release $backup
[pscustomobject]@{ status='PREPARED_NOT_DEPLOYED'; release=$release.id; fromSequence=$active.sequence; fromMigration=$schema;
    targetSequence=$release.sequence; targetMigration=$release.migration; backup=$backup;
    geminiUserKeyPresent=(-not [string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable('GEMINI_API_KEY','User')));
    liveApiRequests=0; ownerConfirmationRequired=$true } | ConvertTo-Json |
    Set-Content -LiteralPath (Join-Path $runtime 'deployment-ready.json') -Encoding UTF8
Write-Host "PREPARED ONLY: V$schema -> V$($release.migration); backup $backup. No services stopped, no source activated, no migration executed."
