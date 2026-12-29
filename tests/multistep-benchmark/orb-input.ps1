# Shared by the trial observers. Only the bound candidate composer can receive a goal.
$L=Split-Path -Parent $PSScriptRoot
$pids=Get-Content "$L/runtime/candidate-pids.json" -Raw | ConvertFrom-Json
$server=Get-Process -Id $pids.serverPid
if (([DateTimeOffset]$server.StartTime.ToUniversalTime()).ToUnixTimeMilliseconds() -ne [long]$pids.serverStartMs) {throw 'STALE_SERVER'}
$java=$server.Path
$pkg=Get-Content "$L/driver/orb-package.txt" -Raw -Encoding UTF8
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
    [DllImport("user32")] public static extern bool GetCursorPos(out PT point);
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
function Assert-Laptop($r) {
    $screens=[Windows.Forms.Screen]::AllScreens
    if($env:NEXA_BENCH_WEB_LAYOUT) {
        if($Case -notin 'Web','CheckPrivate','CheckRegular' -or $env:NEXA_BENCH_BROWSER -notin 'brave','msedge' -or
           $screens.Count -ne 2 -or $env:NEXA_BENCH_WEB_LAYOUT -cnotmatch '^[0-9a-f]{64}$'){throw 'DISPLAY_CHANGED'}
        $selected=@($screens | Where-Object {$_.Primary -and $_.DeviceName -eq $env:NEXA_BENCH_PRIMARY})
        $other=@($screens | Where-Object {-not $_.Primary})
        if($selected.Count -ne 1 -or $other.Count -ne 1){throw 'DISPLAY_CHANGED'}
        $b=$selected[0].Bounds
        $a=$other[0].Bounds
        $check="$($other[0].DeviceName),$($a.X),$($a.Y),$($a.Width),$($a.Height)"
        if($check -ne $env:NEXA_BENCH_INTERNAL -or $b.X -ne 0 -or $b.Y -ne 0 -or $b.IntersectsWith($a)){throw 'DISPLAY_CHANGED'}
    }else{
        if($screens.Count -ne 1){throw 'DISPLAY_CHANGED'}
        $b=$screens[0].Bounds
    }
    if("$($b.X),$($b.Y),$($b.Width),$($b.Height)" -ne $env:NEXA_BENCH_DISPLAY){
        throw 'DISPLAY_CHANGED'
    }
    if($r.IsEmpty -or $r.Width -lt 1 -or $r.Height -lt 1 -or $r.Left -lt $b.Left -or $r.Right -gt $b.Right -or $r.Top -lt $b.Top -or $r.Bottom -gt $b.Bottom){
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
    if((Test-Path -LiteralPath "$L/runtime/stop.request") -or [StopMouse]::GetAncestor([StopMouse]::WindowFromPoint($pt),2).ToInt64() -ne $script:orbHwnd){
        throw 'NOT_HIT_CANDIDATE_ORB'
    }
    $pt
}
function Send-OrbCommand([string[]]$op) {
    if($op[0] -notin 'click','type-file','submit'){throw 'UNEXPECTED_ORB_INPUT'}
    if(Test-Path -LiteralPath "$L/runtime/stop.request"){throw 'TRIAL_STOPPED'}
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
function Submit-OrbGoal {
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
    if ($Case -eq 'Web') { Assert-TestBrowser }
    if ((Read-Composer) -cne $goal) {throw 'COMPOSER_CHANGED'}
    Send-OrbCommand @('submit')
    Write-Observation @{event='SUBMITTED';length=$goal.Length;hwnd=$script:orbHwnd}
}
