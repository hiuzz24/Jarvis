param([Parameter(Mandatory=$true)][string]$Bundle)
$ErrorActionPreference='Stop'
$Project='D:\jarvis'
. (Join-Path $Project 'scripts/dev-update.ps1')
$Bundle=(Resolve-Path $Bundle).Path
$release=Get-Content "$Bundle/release.json" -Raw|ConvertFrom-Json
Assert-DevReleaseManifest $release $Bundle 13
$release|Add-Member -NotePropertyName directory -NotePropertyValue $Bundle
$JarvisRoot=$Project
$entries=@(Assert-DevSourcePatch $release)
$JarvisRoot=Join-Path $Project ('.local/session-11a-work/sandbox-'+[Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $JarvisRoot|Out-Null
function CopyBaseline([string]$Path,[string]$Expected){
 if(-not $Expected){return}
 $dest=Join-Path $JarvisRoot $Path
 New-Item -ItemType Directory -Force (Split-Path $dest -Parent)|Out-Null
 Copy-Item -LiteralPath (Join-Path $Project $Path) -Destination $dest -Force
 Assert-DevReleaseHash $JarvisRoot $Path $Expected
}
foreach($e in $entries){CopyBaseline $e.path $e.beforeSha256}
foreach($e in @(Read-DevJsonArray "$Bundle/web-source-baseline.json")){CopyBaseline $e.path $e.beforeSha256}
Copy-Item "$Project/scripts" "$JarvisRoot/scripts" -Recurse -Force
$runtime=Join-Path $JarvisRoot '.local/runtime'
$null=New-Item -ItemType Directory -Force $runtime,"$JarvisRoot/jarvis-desktop/angular","$JarvisRoot/.local/desktop-test/angular"
$activeReleasePath=Join-Path $runtime 'active-release.json'
$pendingUpdate=Join-Path $runtime 'update-pending.txt'
Copy-Item "$Project/.local/runtime/active-release.json" $activeReleasePath
$serverJar='jarvis-server/target/jarvis-server-0.0.1.jar'
$agentJar='jarvis-agent/target/jarvis-agent-0.0.1.jar'
$serverPath=Join-Path $JarvisRoot $serverJar
$agentPath=Join-Path $JarvisRoot $agentJar
$active=Get-Content $activeReleasePath -Raw|ConvertFrom-Json
CopyBaseline $serverJar $active.serverSha256
CopyBaseline $agentJar $active.agentSha256
Set-Content "$JarvisRoot/jarvis-desktop/angular/index.html" 'old'
Set-Content "$JarvisRoot/.local/desktop-test/angular/index.html" 'old'
Set-Content "$JarvisRoot/.local/desktop-test/JARVIS.exe" 'old'
$discoveryPath=Join-Path $JarvisRoot ('.local/'+$release.id)
Copy-Item -LiteralPath $Bundle -Destination $discoveryPath -Recurse
$discovered=Get-DevRelease 13
if($discovered.sequence -ne $release.sequence){throw 'Discovery failed'}
function Assert-DevDesktopClosed {}
function Stop-DevJar {}
function Stop-DevWeb {}
function Assert-DevPort {}
$script:schema=13
function Get-DevSchema {$script:schema}
function Start-DevServer {$script:schema=14}
function Start-DevAgent([string]$InstallPath){Set-DevArtifact $InstallPath $agentPath $release.agentSha256}
function Start-DevWeb {}
function Write-DevPhase([string]$Status){Write-Output $Status}
function Backup-DevRelease([string]$Backup){
 New-Item -ItemType Directory $Backup|Out-Null
 Copy-Item $serverPath "$Backup/server.jar"
 Copy-Item $agentPath "$Backup/agent.jar"
 Set-Content "$Backup/jarvis.dump" 'SIMULATED'
}
try{Install-DevRelease $discovered 13;throw 'Missing review rejection'}catch{if($_.Exception.Message -notlike '*Owner confirmation required*'){throw}}
$css=Get-ChildItem "$discoveryPath/angular" -Filter 'styles-*.css'|Select-Object -First 1
$bytes=[IO.File]::ReadAllBytes($css.FullName)
try{
 [IO.File]::AppendAllText($css.FullName,'tamper')
 try{Assert-DevReleaseManifest $discovered $discoveryPath 13;throw 'Missing tamper rejection'}catch{if($_.Exception.Message -notlike '*SHA-256 mismatch*'){throw}}
}finally{[IO.File]::WriteAllBytes($css.FullName,$bytes)}
$script:ownerApprovedRelease=$release.id
Install-DevRelease $discovered 13
Assert-DevReleaseHash "$JarvisRoot/.local/desktop-test" 'JARVIS.exe' $release.desktopSha256
Assert-DevReleaseHash "$JarvisRoot/jarvis-desktop/angular" 'index.html' $release.uiIndexSha256
if((Get-Content $activeReleasePath -Raw|ConvertFrom-Json).sequence -ne $release.sequence -or (Test-Path $pendingUpdate)){throw 'Active manifest commit failed'}
'DISCOVERY_TAMPER_OWNER_GATE_AND_SANDBOX_INSTALL_PASS (DB AND PROCESS LIFECYCLE SIMULATED)'
