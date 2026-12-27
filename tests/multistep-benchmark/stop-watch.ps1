# The only input target is the verified 1135 Orb. StopProbe announces its own counts.
param([string]$Case,[string]$GoalFile,[string]$Out,[string]$Done,[int]$MaxSeconds=40)
$ErrorActionPreference='Stop'
if($Case -ne 'Probe'){throw 'STOP_PROBE_ONLY'}
$L=Split-Path -Parent $PSScriptRoot
$pids=Get-Content "$L/runtime/candidate-pids.json" -Raw | ConvertFrom-Json
$java=(Get-Process -Id $pids.serverPid).Path
$pkg=Get-Content "$L/driver/stop-package.txt" -Raw -Encoding UTF8
$probeId=[int]$env:NEXA_STOP_PROBE_PID
if($probeId -lt 1){throw 'PROBE_ID_MISSING'}
Add-Type -AssemblyName System.Windows.Forms,UIAutomationClient,UIAutomationTypes
$A=[Windows.Automation.AutomationElement]
$PC=[Windows.Automation.PropertyCondition]
$CT=[Windows.Automation.ControlType]
Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class StopMouse {
    [StructLayout(LayoutKind.Sequential)] public struct PT { public int X,Y; }
    [DllImport("user32")] public static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
    [DllImport("user32")] public static extern bool SetCursorPos(int x,int y);
    [DllImport("user32")] public static extern IntPtr WindowFromPoint(PT p);
    [DllImport("user32")] public static extern IntPtr GetAncestor(IntPtr h,uint flags);
    [DllImport("user32")] public static extern void mouse_event(uint flags,int x,int y,uint d,IntPtr extra);
    public static long Press() {
        long down = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        try { mouse_event(2,0,0,0,IntPtr.Zero); System.Threading.Thread.Sleep(20); }
        finally { mouse_event(4,0,0,0,IntPtr.Zero); }
        return down;
    }
}
'@
[void][StopMouse]::SetThreadDpiAwarenessContext([IntPtr](-4))
function Write-Observation($data) {
    $data.at=[DateTime]::UtcNow.ToString('o')
    [IO.File]::AppendAllText($Out,(ConvertTo-Json -InputObject $data -Depth 5 -Compress)+[Environment]::NewLine)
}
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
function Assert-Laptop($r) {
    if($r.IsEmpty -or $r.Width -lt 1 -or $r.Height -lt 1 -or $r.Left -lt -1920 -or $r.Right -gt 0 -or $r.Top -lt 0 -or $r.Bottom -gt 1080){
        throw 'OUTSIDE_LAPTOP'
    }
}
function Get-OrbWindow {
    $p=Get-Process -Id $pids.orbPid
    if($p.Path -ne [IO.Path]::GetFullPath("$pkg/desktop/JARVIS.exe") -or
        ([DateTimeOffset]$p.StartTime.ToUniversalTime()).ToUnixTimeMilliseconds() -ne [long]$pids.orbStartMs){
        throw 'WRONG_CANDIDATE'
    }
    $wins=@($A::RootElement.FindAll('Children',$PC::new($A::ProcessIdProperty,[int]$pids.orbPid)) | Where-Object {
        $_.Current.Name -eq 'NEXA' -and -not $_.Current.IsOffscreen -and $_.Current.NativeWindowHandle
    })
    if($wins.Count -ne 1){throw 'ORB_NOT_UNIQUE'}
    $window=$wins[0]
    Assert-Laptop $window.Current.BoundingRectangle
    if($script:orbHwnd -and $script:orbHwnd -ne $window.Current.NativeWindowHandle){throw 'ORB_WINDOW_REPLACED'}
    $script:orbHwnd=[long]$window.Current.NativeWindowHandle
    $window
}
function Get-Composer($window) {
    $edits=@($window.FindAll('Descendants',$PC::new($A::ControlTypeProperty,$CT::Edit)) | Where-Object {
        -not $_.Current.IsOffscreen -and $_.Current.BoundingRectangle.Width -gt 20 -and $_.Current.IsEnabled
    })
    if($edits.Count -gt 1){throw 'AMBIGUOUS_COMPOSER'}
    if($edits.Count -eq 1){$edits[0]}
}
function Get-OrbButton([string]$kind) {
    $win=Get-OrbWindow
    $buttons=@($win.FindAll('Descendants',$PC::new($A::ControlTypeProperty,$CT::Button)) | Where-Object {
        ($kind -eq 'ball' -and $_.Current.Name.StartsWith('NEXA · ')) -or
        ($kind -eq 'stop' -and $_.Current.Name -eq 'Dừng khẩn cấp')
    })
    if($buttons.Count -ne 1 -or -not $buttons[0].Current.IsEnabled){throw "BUTTON_NOT_AVAILABLE_$kind"}
    $buttons[0]
}
function Get-OrbPoint($element) {
    $r=$element.Current.BoundingRectangle
    Assert-Laptop $r
    $pt=New-Object StopMouse+PT
    $pt.X=[int]($r.Left+$r.Width/2)
    $pt.Y=[int]($r.Top+$r.Height/2)
    if($pt.X -ge 0 -or $pt.Y -ge 1080 -or [StopMouse]::GetAncestor([StopMouse]::WindowFromPoint($pt),2).ToInt64() -ne $script:orbHwnd){
        throw 'NOT_HIT_CANDIDATE_ORB'
    }
    $pt
}
function Send-OrbCommand([string[]]$op) {
    $null=Get-OrbWindow
    $a=@('-Duser.timezone=UTC','-Dfile.encoding=UTF-8','-cp',"$L/driver/classes;$pkg/jarvis-agent-0.0.1.jar",
        'dev.jarvis.agent.tools.CandidateNexaOrbInput',"$($pids.orbPid)","$($pids.orbStartMs)","$script:orbHwnd")+$op
    $ErrorActionPreference='Continue'
    $null=& $java @a 2>&1
    $code=$LASTEXITCODE
    $ErrorActionPreference='Stop'
    if($code){throw "ORB_INPUT_FAILED_$($op[0])"}
}
function Read-Composer {
    $e=Get-Composer (Get-OrbWindow)
    if(-not $e -or -not $e.Current.HasKeyboardFocus){throw 'ORB_COMPOSER_NOT_FOCUSED'}
    $e.GetCurrentPattern([Windows.Automation.ValuePattern]::Pattern).Current.Value
}
function Submit-Probe {
    $e=Get-Composer (Get-OrbWindow)
    if(-not $e){
        $p=Get-OrbPoint (Get-OrbButton 'ball')
        Send-OrbCommand @('click',"$($p.X)","$($p.Y)")
        Write-Observation @{event='ORB_BALL_CLICKED';hwnd=$script:orbHwnd}
        for($i=0;$i -lt 30 -and -not $e;$i++){
            Start-Sleep -Milliseconds 100
            $e=Get-Composer (Get-OrbWindow)
        }
    }
    if(-not $e){throw 'ORB_COMPOSER_NOT_FOUND'}
    # Use settled bounds; never toggle twice or clear a pre-existing draft.
    Start-Sleep -Milliseconds 300
    $p=Get-OrbPoint (Get-Composer (Get-OrbWindow))
    Send-OrbCommand @('click',"$($p.X)","$($p.Y)")
    $typed=Read-Composer
    if($null -eq $typed -or $typed.Length -ne 0){throw 'ORB_COMPOSER_NOT_EMPTY'}
    $goal=[IO.File]::ReadAllText($GoalFile)
    if(-not $goal){throw 'NO_PROBE_GOAL'}
    Send-OrbCommand @('type-file',$GoalFile)
    for($i=0;$i -lt 40;$i++){
        $typed=Read-Composer
        if($typed -ceq $goal){break}
        Start-Sleep -Milliseconds 100
    }
    if($typed -cne $goal){throw 'ORB_COMPOSER_TEXT_MISMATCH'}
    Send-OrbCommand @('submit')
    Write-Observation @{event='SUBMITTED';length=$goal.Length;hwnd=$script:orbHwnd}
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
    $pressed=[StopMouse]::Press()
    Write-Observation @{event='ORB_STOP_INVOKED';pressedMs=$pressed;charactersBefore=$state.probeCharacters;
        lastBeforeMs=$state.lastInputMs;probePid=$probeId;hwnd=$script:orbHwnd}
}
try {
    $before=Get-ProbeState
    if($before.probeCharacters){throw 'PROBE_NOT_EMPTY'}
    Write-Observation @{event='BEFORE';sample=@($before)}
    Submit-Probe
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
    Write-Observation @{event='DRIVER_ERROR';error="$($_.Exception.Message)";line=$_.InvocationInfo.ScriptLineNumber}
    exit 1
}
