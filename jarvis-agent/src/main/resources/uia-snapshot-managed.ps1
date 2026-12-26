[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$OutputEncoding = [Console]::OutputEncoding
$ErrorActionPreference='Stop'
[Console]::OutputEncoding=New-Object Text.UTF8Encoding($false)
if($env:NEXA_UIA_ACTION -ne 'snapshot'){exit 2}
Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
Add-Type -TypeDefinition @'
using System;using System.Text;using System.Runtime.InteropServices;
public static class NexaLegacyPasswordGuard {
 delegate bool Visit(IntPtr window,IntPtr data);
 [DllImport("user32.dll")]static extern bool EnumChildWindows(IntPtr root,Visit visit,IntPtr data);
 [DllImport("user32.dll")]static extern uint GetWindowThreadProcessId(IntPtr window,out uint pid);
 [DllImport("user32.dll")]static extern bool IsWindowVisible(IntPtr window);
 [DllImport("user32.dll")]static extern bool IsWindowEnabled(IntPtr window);
 [DllImport("user32.dll",CharSet=CharSet.Unicode)]static extern int GetClassName(IntPtr window,StringBuilder value,int size);
 [DllImport("user32.dll",EntryPoint="GetWindowLongPtrW")]static extern IntPtr Style64(IntPtr window,int index);
 [DllImport("user32.dll",EntryPoint="GetWindowLongW")]static extern int Style32(IntPtr window,int index);
 public static int[] Owners(long root,int expected){var owners=new System.Collections.Generic.HashSet<int>{expected};int count=0;EnumChildWindows(new IntPtr(root),(window,data)=>{if(++count>800)return false;uint pid;GetWindowThreadProcessId(window,out pid);if(pid!=0&&IsWindowVisible(window))owners.Add((int)pid);return owners.Count<5;},IntPtr.Zero);var list=new int[owners.Count];owners.CopyTo(list);return list;}
 public static int Check(long root,int expected){uint actual;GetWindowThreadProcessId(new IntPtr(root),out actual);if(actual!=(uint)expected)return 3;int count=0,result=0;EnumChildWindows(new IntPtr(root),(window,data)=>{if(++count>800){result=2;return false;}uint pid;GetWindowThreadProcessId(window,out pid);if(!IsWindowVisible(window)||!IsWindowEnabled(window))return true;var name=new StringBuilder(128);GetClassName(window,name,128);string type=name.ToString();if(type.Equals("Edit",StringComparison.OrdinalIgnoreCase)||type.StartsWith("WindowsForms10.EDIT.",StringComparison.OrdinalIgnoreCase)||type.StartsWith("RichEdit",StringComparison.OrdinalIgnoreCase)){long style=IntPtr.Size==8?Style64(window,-16).ToInt64():Style32(window,-16);if((style&0x20)!=0){result=1;return false;}}return true;},IntPtr.Zero);GetWindowThreadProcessId(new IntPtr(root),out actual);return actual==(uint)expected?result:3;}
}
'@
try {
 $expected=[int]$env:NEXA_WINDOW_PID;$handle=[long]$env:NEXA_WINDOW
 $root=[Windows.Automation.AutomationElement]::FromHandle([IntPtr]$handle)
 function ValidRoot {param($e) return $null-ne$e-and$e.Current.ProcessId-eq$expected-and$e.Current.NativeWindowHandle-eq$handle-and$e.Current.IsEnabled-and-not$e.Current.IsOffscreen}
 if(-not(ValidRoot $root)){exit 3}
 $legacy=[NexaLegacyPasswordGuard]::Check($handle,$expected)
 if($legacy -eq 1){'{"private":true,"truncated":false,"refs":[]}';exit 0}
 if($legacy -ne 0){exit 3}
 $owners=[NexaLegacyPasswordGuard]::Owners($handle,$expected)
 $all=$root.FindAll([Windows.Automation.TreeScope]::Descendants,[Windows.Automation.Condition]::TrueCondition)
 foreach($e in $all){$c=$e.Current;if(($owners-contains$c.ProcessId)-and$c.IsEnabled-and-not$c.IsOffscreen-and$c.IsPassword){'{"private":true,"truncated":false,"refs":[]}';exit 0}}
 $kinds=@{50000='button';50002='checkbox';50003='combo';50004='edit';50005='link';50007='listitem';50011='menuitem';50013='radio';50019='tab';50024='treeitem';50030='document'}
 $patterns=@{10000='invoke';10010='select';10015='toggle';10002='value';10004='scroll'}
 $focusRid='';$focusEvidence='NONE'
 try{$f=[Windows.Automation.AutomationElement]::FocusedElement;if($null-ne$f){if($owners-notcontains$f.Current.ProcessId){$focusEvidence='OTHER_PROCESS'}elseif(-not$f.Current.IsPassword){$focusRid=(($f.GetRuntimeId()|ForEach-Object {$_.ToString([Globalization.CultureInfo]::InvariantCulture)}) -join ',')}}}catch{$focusEvidence='UNAVAILABLE'}
 $refs=New-Object 'Collections.Generic.List[object]';$truncated=$false;$seen=0;$pageOffset=0;$pageLimit=256
 if($env:NEXA_UIA_VALUE){$page=$env:NEXA_UIA_VALUE.Split(',');$pageOffset=[int]$page[0];$pageLimit=[int]$page[1]}
 foreach($e in $all){
  $c=$e.Current;if(($owners-notcontains$c.ProcessId)-or-not$c.IsEnabled-or$c.IsOffscreen-or$c.IsPassword){continue}
  $kind=$kinds[$c.ControlType.Id];if(-not$kind){continue}
  if($kind-eq'button'-and$c.AutomationId-in@('Minimize','Maximize','Close')){continue}
  if($kind-eq'menuitem'-and$c.Name-eq'System'){continue}
  $pats=@($e.GetSupportedPatterns()|ForEach-Object {if($patterns.ContainsKey($_.Id)){$patterns[$_.Id]}})
  if(-not$pats.Count){continue};$rid=(($e.GetRuntimeId()|ForEach-Object {$_.ToString([Globalization.CultureInfo]::InvariantCulture)}) -join ',');if(-not$rid){continue}
  if($seen++-lt$pageOffset){continue};if($refs.Count-ge$pageLimit){$truncated=$true;break}
  $hasFocus=$c.HasKeyboardFocus-or($focusRid-and$rid-eq$focusRid);if($hasFocus){$focusEvidence='MATCHED'}
  $entry=@{runtimeId=$rid;kind=$kind;name=$c.Name;patterns=$pats;focused=[bool]$hasFocus}
  if($pats -contains 'scroll'){
   try {
    $pattern=$null
    if($e.TryGetCurrentPattern([Windows.Automation.ScrollPattern]::Pattern,[ref]$pattern)){
     $current=$pattern.Current
     $scroll=@{}
     $horizontal=$current.HorizontalScrollPercent
     $vertical=$current.VerticalScrollPercent
     if($horizontal -ge 0 -and $horizontal -le 100){$scroll.horizontalPercent=$horizontal}
     if($vertical -ge 0 -and $vertical -le 100){$scroll.verticalPercent=$vertical}
     if($scroll.Count){$entry.scroll=$scroll}
    }
   }catch [Windows.Automation.ElementNotAvailableException]{}
  }
  $refs.Add($entry)
 }
 if(-not(ValidRoot $root)){exit 3}
 $documentHost=''
 foreach($doc in $all) {
  $c=$doc.Current
  if($c.ControlType -ne [Windows.Automation.ControlType]::Document -or $c.IsOffscreen -or $owners -notcontains $c.ProcessId){continue}
  $value=$null
  if(-not $c.IsPassword -and $doc.TryGetCurrentPattern([Windows.Automation.ValuePattern]::Pattern,[ref]$value) -and $value.Current.IsReadOnly){
   $address=$null
   if([Uri]::TryCreate($value.Current.Value,[UriKind]::Absolute,[ref]$address) -and $address.Scheme -in 'http','https' -and -not $address.UserInfo){$documentHost=$address.Host}
  }
  break
 }
 if(-not(ValidRoot $root)){exit 3}
 @{private=$false;truncated=$truncated;refs=@($refs.ToArray());focus=$focusEvidence;documentHost=$documentHost}|ConvertTo-Json -Depth 6 -Compress
 exit 0
}catch{exit 3}
