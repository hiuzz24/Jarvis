# No target controls are read here. window-text.ps1 is the independent Windows oracle.
param([string]$Case,[string]$GoalFile,[string]$Out,[string]$Done)
$ErrorActionPreference='Stop'
if($Case -ne 'OrbOnly'){throw 'UNSUPPORTED_CASE'}
. "$PSScriptRoot/orb-input.ps1"
try {
    Submit-OrbGoal
    while(-not (Test-Path -LiteralPath $Done)){
        if(Test-Path -LiteralPath "$L/runtime/stop.request"){throw 'TRIAL_STOPPED'}
        Start-Sleep -Milliseconds 160
    }
} catch {
    $id=$_.Exception.Message
    if($id -notmatch '^[A-Z_0-9]{3,70}$'){$id='OBSERVER_ERROR'}
    Write-Observation @{event='DRIVER_ERROR';line=$_.InvocationInfo.ScriptLineNumber;reason=$id}
    exit 1
}
