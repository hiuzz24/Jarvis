# The only input target is the verified 1135 Orb. StopProbe announces its own counts.
param([string]$Case,[string]$GoalFile,[string]$Out,[string]$Done,[int]$MaxSeconds=40)
$ErrorActionPreference='Stop'
if($Case -ne 'Probe'){throw 'STOP_PROBE_ONLY'}
. "$PSScriptRoot/orb-input.ps1"
$probeId=[int]$env:NEXA_STOP_PROBE_PID
if($probeId -lt 1){throw 'PROBE_ID_MISSING'}
function Get-ProbeState {
    $match=@($A::RootElement.FindAll('Children',$PC::new($A::ProcessIdProperty,$probeId)) | Where-Object {
        -not $_.Current.IsOffscreen -and $_.Current.NativeWindowHandle -and $_.Current.Name -match '^Stop probe n=\d+ at=\d+$'
    })
    if($match.Count -ne 1){throw 'PROBE_NOT_UNIQUE'}
    $r=$match[0].Current.BoundingRectangle
    Assert-Laptop $r
    if($match[0].Current.Name -notmatch '^Stop probe n=(\d+) at=(\d+)$'){throw 'PROBE_UNREADABLE'}
    @{probeCharacters=[int]$Matches[1];lastInputMs=[long]$Matches[2];pid=$probeId}
}
function Press-OrbStop {
    $ball=Get-OrbPoint (Get-OrbButton 'ball')
    if(-not [StopMouse]::SetCursorPos($ball.X,$ball.Y)){throw 'HOVER_FAILED'}
    Start-Sleep -Milliseconds 150
    $target=Get-OrbPoint (Get-OrbButton 'stop')
    if(-not [StopMouse]::SetCursorPos($target.X,$target.Y)){throw 'STOP_HOVER_FAILED'}
    Start-Sleep -Milliseconds 250
    $state=Get-ProbeState
    $b=Get-OrbButton 'stop'
    if($b.Current.IsOffscreen){throw 'STOP_OFFSCREEN'}
    $target=Get-OrbPoint $b
    if(-not [StopMouse]::SetCursorPos($target.X,$target.Y)){throw 'STOP_TARGET_FAILED'}
    $confirmed=Get-OrbPoint (Get-OrbButton 'stop')
    $cursor=New-Object StopMouse+PT
    if(-not [StopMouse]::GetCursorPos([ref]$cursor) -or $confirmed.X -ne $cursor.X -or $confirmed.Y -ne $cursor.Y -or
          (Test-Path -LiteralPath "$L/runtime/stop.request")){throw 'STOP_TARGET_MOVED'}
    $pressed=[StopMouse]::Press()
    Write-Observation @{event='ORB_STOP_INVOKED';pressedMs=$pressed;charactersBefore=$state.probeCharacters;
        lastBeforeMs=$state.lastInputMs;probePid=$probeId;hwnd=$script:orbHwnd}
}
try {
    $before=Get-ProbeState
    if($before.probeCharacters){throw 'PROBE_NOT_EMPTY'}
    Write-Observation @{event='BEFORE';sample=@($before)}
    Submit-OrbGoal
    $clock=[Diagnostics.Stopwatch]::StartNew()
    $sent=$false
    while($clock.Elapsed.TotalSeconds -lt $MaxSeconds -and -not (Test-Path -LiteralPath $Done)){
        $state=Get-ProbeState
        if($state.probeCharacters -ge 1 -and -not $sent){
            $sent=$true
            Write-Observation @{event='FIRST_OBSERVED_INPUT';sample=@($state)}
            Press-OrbStop
            foreach($ms in 100,400,1000,2000){
                Start-Sleep -Milliseconds $ms
                Write-Observation @{event='AFTER_STOP';sample=@(Get-ProbeState)}
            }
        }
        Start-Sleep -Milliseconds 25
    }
    Write-Observation @{event='FINAL';sample=@(Get-ProbeState)}
} catch {
    $id=$_.Exception.Message
    if($id -notmatch '^[A-Z_0-9]{3,70}$'){$id='OBSERVER_ERROR'}
    Write-Observation @{event='DRIVER_ERROR';error=$id;line=$_.InvocationInfo.ScriptLineNumber}
    exit 1
}
