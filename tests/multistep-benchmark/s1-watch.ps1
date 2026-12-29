# S1 only. No text or mouse trajectory is collected. Only the isolated Orb receives a command and a Stop.
param([string]$Case,[string]$GoalFile,[string]$Out,[string]$Done,[int]$MaxSeconds=40)
$ErrorActionPreference='Stop'
if($Case -ne 'Probe' -or $env:S1_MODE -notin @('type','drag')){throw 'S1_PROBE_ONLY'}
. "$PSScriptRoot/orb-input.ps1"
$probeId=[int]$env:NEXA_STOP_PROBE_PID
$bound=$env:NEXA_BENCH_BOUNDARY -split ':'
if($probeId -le 0 -or $bound.Count -ne 3 -or [long]$bound[0] -ne $probeId -or [long]$bound[2] -lt 1){throw 'PROBE_ID_MISSING'}
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class ProbeButton {
    [DllImport("user32.dll")] static extern short GetAsyncKeyState(int key);
    public static bool Held() { return GetAsyncKeyState(1)<0; }
}
'@
function Get-S1State {
    if(Test-Path -LiteralPath "$L/runtime/stop.request"){throw 'TRIAL_INTERRUPTED'}
    $p=Get-Process -Id $probeId -ErrorAction Stop
    if($p.MainWindowHandle.ToInt64() -ne [long]$bound[2] -or ([DateTimeOffset]$p.StartTime).ToUnixTimeMilliseconds() -ne [long]$bound[1]){
        throw 'PROBE_ID_CHANGED'
    }
    $node=$A::FromHandle([IntPtr]([long]$bound[2]))
    if($node.Current.IsOffscreen -or $node.Current.ProcessId -ne $probeId){throw 'PROBE_WRONG_WINDOW'}
    Assert-Laptop $node.Current.BoundingRectangle
    if($node.Current.Name -notmatch '^Stop probe (type|drag) (\d+) ([01]) (\d+) (\d+) ([01]) ([01]) ([01]) (\d+) (\d+) ([01])$'){throw 'BAD_PROBE_STATE'}
    if($Matches[1] -cne $env:S1_MODE -or $Matches[11] -ne '1'){throw 'PROBE_MISDIRECTED'}
    @{kind=$Matches[1];characters=[int]$Matches[2];prefix=$Matches[3] -eq '1';down=[int]$Matches[4];up=[int]$Matches[5];
      moved=$Matches[6] -eq '1';dropped=$Matches[7] -eq '1';held=$Matches[8] -eq '1';
      firstMs=[long]$Matches[9];lastMs=[long]$Matches[10];pid=$probeId;
      physicalHeld=[ProbeButton]::Held();sampleMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()}
}
function Invoke-S1Stop {
    $b=Get-OrbButton 'stop'
    $null=Get-OrbPoint $b
    if($b.Current.IsOffscreen){throw 'STOP_OFFSCREEN'}
    $invoke=$b.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern)
    $s=Get-S1State
    if($s.kind -eq 'drag' -and (-not $s.held -or -not $s.physicalHeld -or $s.down -ne 1 -or $s.up -ne 0 -or -not $s.moved)){throw 'NO_HELD_DRAG'}
    if($s.kind -eq 'type' -and ($s.characters -le 0 -or $s.characters -ge 640 -or -not $s.prefix)){throw 'NO_PARTIAL_PREFIX'}
    $null=Get-OrbPoint $b
    $when=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $invoke.Invoke()
    Write-Observation @{event='S1_STOP_INVOKED';invokedMs=$when;route='ORB_ACCESSIBLE_BUTTON';sample=@($s);hwnd=$script:orbHwnd}
}
try {
    $before=Get-S1State
    if($before.characters -or $before.down -or $before.up -or $before.held -or $before.physicalHeld -or $before.firstMs){throw 'PROBE_NOT_EMPTY'}
    Write-Observation @{event='BEFORE';sample=@($before)}
    Submit-OrbGoal
    $clock=[Diagnostics.Stopwatch]::StartNew()
    while($clock.Elapsed.TotalSeconds -lt $MaxSeconds -and -not (Test-Path -LiteralPath $Done)){
        $s=Get-S1State
        if(($s.kind -eq 'type' -and $s.characters -gt 0) -or ($s.kind -eq 'drag' -and $s.moved)){
            Invoke-S1Stop
            foreach($ms in 100,400,1000,1500){
                Start-Sleep -Milliseconds $ms
                Write-Observation @{event='AFTER_STOP';sample=@(Get-S1State)}
            }
            break
        }
        Start-Sleep -Milliseconds 20
    }
    Write-Observation @{event='FINAL';sample=@(Get-S1State)}
} catch {
    $id=$_.Exception.Message
    if($id -notmatch '^[A-Z_0-9]{3,70}$'){$id='OBSERVER_ERROR'}
    Write-Observation @{event='DRIVER_ERROR';error=$id;line=$_.InvocationInfo.ScriptLineNumber}
    exit 1
}
