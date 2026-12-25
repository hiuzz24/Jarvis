<#
G3 measurement only. For each app kind in the config, finds the one window whose title matches, finds the one
configured control in it, and for each method records the foreground window before and after the attempt.
No data changes: toggles are toggled back, values are written back unchanged, scrolls are undone.
Needs a fresh quiet window from the Owner. Exit code 0 means the run finished; scoring is score.cjs.
#>
param([Parameter(Mandatory)] [string]$Config, [Parameter(Mandatory)] [string]$Out)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class NexaMatrixWin32 {
    [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr hwnd, uint msg, IntPtr wp, IntPtr lp);
    [DllImport("user32.dll")] public static extern bool ScreenToClient(IntPtr hwnd, ref POINT p);
    [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] public static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extra);
    [StructLayout(LayoutKind.Sequential)] public struct POINT { public int X; public int Y; }
    public static void PostClick(IntPtr hwnd, int sx, int sy) {
        var p = new POINT { X = sx, Y = sy }; ScreenToClient(hwnd, ref p);
        var lp = new IntPtr((p.Y << 16) | (p.X & 0xFFFF));
        PostMessage(hwnd, 0x0201, new IntPtr(1), lp); PostMessage(hwnd, 0x0202, IntPtr.Zero, lp);
    }
    public static void RealClick(int sx, int sy) { SetCursorPos(sx, sy); mouse_event(0x0002, 0, 0, 0, UIntPtr.Zero); mouse_event(0x0004, 0, 0, 0, UIntPtr.Zero); }
}
'@
$cfg = Get-Content -Raw $Config | ConvertFrom-Json
$root = [Windows.Automation.AutomationElement]::RootElement
$writer = [IO.StreamWriter]::new($Out, $true, [Text.UTF8Encoding]::new($false))

function Find-Target($kind) {
    $wins = $root.FindAll([Windows.Automation.TreeScope]::Children, [Windows.Automation.Condition]::TrueCondition) |
        Where-Object { $_.Current.Name -match $kind.windowTitle }
    if (@($wins).Count -ne 1) { return $null }
    $win = @($wins)[0]
    $conds = @()
    if ($kind.control.automationId) { $conds += [Windows.Automation.PropertyCondition]::new([Windows.Automation.AutomationElement]::AutomationIdProperty, $kind.control.automationId) }
    if ($kind.control.name) { $conds += [Windows.Automation.PropertyCondition]::new([Windows.Automation.AutomationElement]::NameProperty, $kind.control.name) }
    if ($kind.control.controlType) { $conds += [Windows.Automation.PropertyCondition]::new([Windows.Automation.AutomationElement]::ControlTypeProperty, [Windows.Automation.ControlType]::($kind.control.controlType)) }
    $cond = if ($conds.Count -eq 1) { $conds[0] } else { [Windows.Automation.AndCondition]::new([Windows.Automation.Condition[]]$conds) }
    $found = $win.FindAll([Windows.Automation.TreeScope]::Descendants, $cond)
    if ($found.Count -ne 1) { return $null }
    return @{ window = $win; control = $found[0] }
}

function Pattern($el, $p) { $o = $null; if ($el.TryGetCurrentPattern($p, [ref]$o)) { return $o } return $null }

function Invoke-Method($method, $t) {
    $c = $t.control; $hwnd = [IntPtr]$t.window.Current.NativeWindowHandle
    $r = $c.Current.BoundingRectangle; $cx = [int]($r.X + $r.Width / 2); $cy = [int]($r.Y + $r.Height / 2)
    switch ($method) {
        'uia_invoke_or_toggle' {
            $tg = Pattern $c ([Windows.Automation.TogglePattern]::Pattern)
            if ($tg) { $tg.Toggle(); Start-Sleep -Milliseconds 50; $tg.Toggle(); return $true }
            $iv = Pattern $c ([Windows.Automation.InvokePattern]::Pattern); if (-not $iv) { throw 'PATTERN_UNSUPPORTED' }
            $iv.Invoke(); return $true
        }
        'uia_setvalue_same' {
            $v = Pattern $c ([Windows.Automation.ValuePattern]::Pattern); if (-not $v -or $v.Current.IsReadOnly) { throw 'PATTERN_UNSUPPORTED' }
            $before = $v.Current.Value; $v.SetValue($before); return ($v.Current.Value -eq $before)
        }
        'uia_scroll' {
            $s = Pattern $c ([Windows.Automation.ScrollPattern]::Pattern); if (-not $s -or -not $s.Current.VerticallyScrollable) { throw 'PATTERN_UNSUPPORTED' }
            $b = $s.Current.VerticalScrollPercent
            $s.Scroll([Windows.Automation.ScrollAmount]::NoAmount, [Windows.Automation.ScrollAmount]::SmallIncrement); $a = $s.Current.VerticalScrollPercent
            $s.Scroll([Windows.Automation.ScrollAmount]::NoAmount, [Windows.Automation.ScrollAmount]::SmallDecrement)
            return ($a -ne $b)
        }
        'msaa_default_action' {
            $l = Pattern $c ([Windows.Automation.LegacyIAccessiblePattern]::Pattern)
            if (-not $l -or [string]::IsNullOrEmpty($l.Current.DefaultAction)) { throw 'PATTERN_UNSUPPORTED' }
            $l.DoDefaultAction(); return $true
        }
        'postmessage_click' { [NexaMatrixWin32]::PostClick($hwnd, $cx, $cy); return $null }
        'sendinput_click' { [NexaMatrixWin32]::RealClick($cx, $cy); return $null }
    }
}

$reps = [Math]::Max(5, [int]$cfg.repetitions)
foreach ($kind in $cfg.kinds) {
    foreach ($method in $cfg.methods) {
        for ($i = 1; $i -le $reps; $i++) {
            $row = [ordered]@{ appKind = $kind.kind; method = $method; rep = $i; at = (Get-Date).ToUniversalTime().ToString('o') }
            try {
                $t = Find-Target $kind
                if (-not $t) { throw 'TARGET_NOT_UNIQUE' }
                $hwnd = [int64]$t.window.Current.NativeWindowHandle
                $before = [int64][NexaMatrixWin32]::GetForegroundWindow()
                $effect = Invoke-Method $method $t
                Start-Sleep -Milliseconds ([int]$cfg.settleMs)
                $after = [int64][NexaMatrixWin32]::GetForegroundWindow()
                $row.foregroundBefore = $before; $row.foregroundAfter = $after; $row.targetHwnd = $hwnd
                $row.targetRaised = ($before -ne $hwnd -and $after -eq $hwnd)
                $row.effectObserved = $effect
            } catch {
                $msg = $_.Exception.Message
                $row.error = if ($msg -match '^(PATTERN_UNSUPPORTED|TARGET_NOT_UNIQUE)$') { $msg } else { $_.Exception.GetType().Name }
            }
            $writer.WriteLine(($row | ConvertTo-Json -Compress))
            $writer.Flush()
        }
    }
}
$writer.Dispose()
