# Read-only oracle: every visible top-level window with its process, rectangle, title and (for -TextOf) its UIA names,
# values and document text. Never focuses, clicks or types.
param([string]$TextOf='',[string]$Heading='')
$ErrorActionPreference='SilentlyContinue';[Console]::OutputEncoding=[Text.Encoding]::UTF8
Add-Type -AssemblyName UIAutomationClient,UIAutomationTypes
Add-Type 'using System;using System.Runtime.InteropServices;public class Q{[DllImport("dwmapi.dll")]public static extern int DwmGetWindowAttribute(IntPtr h,int a,out int v,int s);[DllImport("user32.dll")]public static extern bool SetProcessDpiAwarenessContext(IntPtr c);}'
[void][Q]::SetProcessDpiAwarenessContext([IntPtr](-4))
$A=[Windows.Automation.AutomationElement];$any=[Windows.Automation.Condition]::TrueCondition
$exclude=@($env:NEXA_ORACLE_EXCLUDE -split ',')
$out=foreach($w in $A::RootElement.FindAll('Children',$any)){
  $c=$w.Current;$h=$c.NativeWindowHandle;if(-not $h -or -not $c.Name){continue}
  $cloak=0;[void][Q]::DwmGetWindowAttribute([IntPtr]$h,14,[ref]$cloak,4);if($cloak){continue}
  $n=(Get-Process -Id $c.ProcessId).Name;$r=$c.BoundingRectangle;$text=@()
  if($exclude -notcontains [string]$h -and $TextOf -and $n -match "^($TextOf)$"){
    foreach($e in $w.FindAll('Descendants',$any)){
      $x=$e.Current;if($x.Name){$text+=$x.Name}
      $v=$null;if(-not $x.IsPassword -and $e.TryGetCurrentPattern([Windows.Automation.ValuePattern]::Pattern,[ref]$v)){$text+=$v.Current.Value}
      # Edge pages are judged by title, address and names; reading a whole page here takes many seconds.
      $p=$null;if($n -eq 'Notepad' -and $x.ControlType -eq [Windows.Automation.ControlType]::Document -and $e.TryGetCurrentPattern([Windows.Automation.TextPattern]::Pattern,[ref]$p)){$text+=$p.DocumentRange.GetText(4000)}
      if($text.Count -gt 1500){break}
    }
  }
  $heads=@()
  if($exclude -notcontains [string]$h -and $Heading -and $n -eq 'msedge'){
    # A heading counts only when it is inside the window, not when it is merely somewhere on the page. Anything inside a link (the table of contents) does not count.
    foreach($e in $w.FindAll('Descendants',[Windows.Automation.PropertyCondition]::new($A::NameProperty,$Heading))){$x=$e.Current;$b=$x.BoundingRectangle
      $up=$e;$link=$false;foreach($i in 0..3){if($up){if($up.Current.ControlType -in [Windows.Automation.ControlType]::Hyperlink,[Windows.Automation.ControlType]::ListItem,[Windows.Automation.ControlType]::Edit){$link=$true};$up=[Windows.Automation.TreeWalker]::ControlViewWalker.GetParent($up)}}
      if(-not $link -and -not $x.IsOffscreen -and $b.Height -gt 0 -and $b.Top -ge $r.Top -and $b.Bottom -le $r.Bottom){$heads+=$Heading}}
  }
  $epoch=try{(Get-Process -Id $c.ProcessId -ErrorAction Stop).StartTime.ToFileTimeUtc()}catch{0}
  [ordered]@{hwnd=$h;pid=$c.ProcessId;started=$epoch;y=if($r.IsEmpty){-1}else{[int]$r.Y};width=if($r.IsEmpty){0}else{[int]$r.Width};height=if($r.IsEmpty){0}else{[int]$r.Height};process=$n;title=$c.Name;x=if($r.IsEmpty){-1}else{[int]$r.X};text=($text -join "`n");onscreen=($heads -join "`n")}
}
ConvertTo-Json -InputObject @($out) -Depth 4 -Compress
