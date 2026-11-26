param([string]$ProjectRoot = (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)))
$ErrorActionPreference='Stop'
. "$ProjectRoot/scripts/dev-update.ps1"
$work=Join-Path (Join-Path $ProjectRoot '.local') ('install-test-'+[Guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory -Path $work
$directory=Join-Path $ProjectRoot '.local/session-10-2-7-gemini-auto-fallback'
$release=Get-Content "$directory/release.json" -Raw|ConvertFrom-Json
$release|Add-Member -NotePropertyName directory -NotePropertyValue $directory
$entries=@(Read-DevJsonArray "$directory/source-manifest.json")
foreach($entry in $entries){
    if($entry.beforeSha256){
        $target=Join-Path $work $entry.path
        $null=New-Item -ItemType Directory -Force (Split-Path $target -Parent)
        Copy-Item -LiteralPath (Join-Path $ProjectRoot $entry.path) -Destination $target
    }
}
$JarvisRoot=$work
foreach($file in @(Read-DevJsonArray "$directory/web-source-baseline.json")) {
    if($file.beforeSha256){
        $target=Join-Path $work $file.path
        $null=New-Item -ItemType Directory -Force (Split-Path $target -Parent)
        Copy-Item -LiteralPath (Join-Path $ProjectRoot $file.path) -Destination $target
    }
}
$runtime=Join-Path $work '.local/runtime';$null=New-Item -ItemType Directory -Force $runtime
$activeReleasePath=Join-Path $runtime 'active-release.json'
$pendingUpdate=Join-Path $runtime 'update-pending.txt'
$serverJar='jarvis-server/target/jarvis-server-0.0.1.jar';$agentJar='jarvis-agent/target/jarvis-agent-0.0.1.jar'
$serverPath=Join-Path $work $serverJar;$agentPath=Join-Path $work $agentJar
foreach($pair in @(@("$ProjectRoot/jarvis-server/target/jarvis-server-0.0.1.jar",$serverPath),@("$ProjectRoot/jarvis-agent/target/jarvis-agent-0.0.1.jar",$agentPath))){
    $null=New-Item -ItemType Directory -Force (Split-Path $pair[1] -Parent);Copy-Item -LiteralPath $pair[0] -Destination $pair[1]
}
Copy-Item "$ProjectRoot/.local/runtime/active-release.json" $activeReleasePath
$assets=Join-Path $work 'jarvis-desktop/angular';$null=New-Item -ItemType Directory -Force $assets
Set-Content "$assets/index.html" 'old UI'
Copy-Item -LiteralPath "$ProjectRoot/scripts" -Destination "$work/scripts" -Recurse -Force
# Intentional simulation boundary: lifecycle and DB are mocked; actual deployment
# functions, JAR replacement, source guards, asset copies and manifest commit run.
$script:schema=12;$script:events=@();$script:ownerApprovedRelease=$release.id
function Get-DevSchema {$script:schema}
function Backup-DevRelease([string]$Backup){
    $script:events+='backup';$null=New-Item -ItemType Directory $Backup
    Copy-Item $serverPath "$Backup/server.jar";Copy-Item $agentPath "$Backup/agent.jar"
    Set-Content "$Backup/jarvis.dump" 'MOCK DATABASE - not a restore test'
}
function Assert-DevDesktopClosed {$script:events+='desktop-closed'}
function Stop-DevWeb {$script:events+='stop-web'}
function Stop-DevJar([string]$Jar){$script:events+="stop-$Jar"}
function Assert-DevPort {}
function Start-DevServer {$script:events+='start-server';$script:schema=13}
function Start-DevAgent([string]$InstallPath){Set-DevArtifact $InstallPath $agentPath $release.agentSha256;$script:events+='start-agent'}
function Start-DevWeb {$script:events+='start-web'}
function Write-DevPhase([string]$Status){Write-Output $Status}
$newFile=Join-Path $work 'jarvis-web/src/newer-ui.ts'
Set-Content -LiteralPath $newFile 'newer owner UI change'
try {
    $rejected=$false
    try { Install-DevRelease $release 12 } catch { if($_.Exception.Message -notmatch 'Web source added since packaging'){throw};$rejected=$true }
    if(-not $rejected -or (Test-Path $pendingUpdate)){throw 'New UI protection failed before mutation'}
} finally { Remove-Item -LiteralPath $newFile }
'NEWER_UI_SOURCE_REJECTION_PASS'
Install-DevRelease $release 12
$active=Get-Content $activeReleasePath -Raw|ConvertFrom-Json
if($active.sequence-ne1027 -or $active.migration-ne13){throw 'Manifest commit mismatch'}
if(Test-Path $pendingUpdate){throw 'Pending marker not removed'}
foreach($entry in $entries){Assert-DevReleaseHash $work $entry.path $entry.afterSha256}
Assert-DevReleaseHash $assets 'index.html' $release.uiIndexSha256
if(($script:events-join',')-notmatch 'backup,stop-web,stop-jarvis-agent.+stop-jarvis-server.+start-server,start-agent,start-web'){throw 'Incorrect install ordering'}
'ISOLATED_INSTALL_FILES_AND_ORDER_PASS lifecycle/DB simulated; real filesystem/hash/patch/backup/manifest operations'
# Changed source must be rejected before a second application, not overwritten.
try {$null=Assert-DevSourcePatch $release;throw 'Unexpected second patch success'}catch{if($_.Exception.Message-notmatch 'SHA-256 mismatch|already exists'){throw}}
'SOURCE_CONFLICT_REJECTION_PASS'
# Discovery must consider the whole release, even when the Agent is unchanged.
$local=Join-Path $work '.local';$candidate=Join-Path $local $release.id
Copy-Item $directory $candidate -Recurse
$script:sourceRoot=$work
$script:JarvisRoot=$work
$script:schema=12
# Restore only active JARs/manifest for discovery. Source is independently checked
# immediately before installation rather than making ordinary startup impossible.
Copy-Item "$ProjectRoot/jarvis-server/target/jarvis-server-0.0.1.jar" $serverPath -Force
Copy-Item "$ProjectRoot/jarvis-agent/target/jarvis-agent-0.0.1.jar" $agentPath -Force
Copy-Item "$ProjectRoot/.local/runtime/active-release.json" $activeReleasePath -Force
$found=Get-DevRelease 12
if($found.sequence-ne1027){throw 'Discovery did not return 1027'}
'DISCOVERY_1027_PASS'
