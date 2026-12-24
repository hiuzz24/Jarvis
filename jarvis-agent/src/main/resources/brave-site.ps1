$ErrorActionPreference='Stop'
Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
$walker=[Windows.Automation.TreeWalker]::ControlViewWalker
$ct=[Windows.Automation.ControlType]
function Read-ChromeFrame($node,$depth) {
 if($depth -gt 20 -or $script:visited -gt 700){return}
 $script:visited++
 $kind=$node.Current.ControlType
 if($kind -eq $ct::Document -or $kind -eq $ct::Menu -or $kind -eq $ct::List -or $kind -eq $ct::Tree){return}
 if($kind -eq $ct::TabItem){
   $script:total++
   $label=$node.Current.Name
   if($label -match '(?i)(?:^|[-–— ]+)YouTube(?:$|[, -])'){$script:yt+=$node}
   if($label -match '(?i)^(?:\(\d+\)\s*)?(?:Messenger|Facebook Messenger)(?:$|[ ,|–-])'){$script:mes+=$node}
   return
 }
 if($kind -eq $ct::Edit){
   if($node.Current.ClassName -match 'Omnibox|LocationBar' -or $node.Current.AutomationId -eq 'addressEditBox'){$script:address+=$node}
   return
 }
 if($kind -in @($ct::Button,$ct::Text,$ct::Image,$ct::MenuItem,$ct::Hyperlink)){return}
 for($ch=$walker.GetFirstChild($node);$null -ne $ch;$ch=$walker.GetNextSibling($ch)){Read-ChromeFrame $ch ($depth+1)}
}
function Read-Frame($proc){
 $script:visited=0;$script:total=0;$script:yt=@();$script:mes=@();$script:address=@()
 $root=[Windows.Automation.AutomationElement]::FromHandle($proc.MainWindowHandle)
 if($root.Current.ProcessId -ne $proc.Id){throw 'scope'}
 Read-ChromeFrame $root 0
}
function Test-Selected($node){$node.GetCurrentPattern([Windows.Automation.SelectionItemPattern]::Pattern).Current.IsSelected}

function Test-Destination {
 if($script:address.Count -ne 1){return $false}
 $v=$script:address[0].GetCurrentPattern([Windows.Automation.ValuePattern]::Pattern).Current.Value
 if($env:NEXA_SITE -eq 'youtube'){return $v -match '^(?:https://)?(?:www\.|m\.)?youtube\.com(?:/|$)'}
 return $v -match '^(?:https://)?(?:www\.|m\.)?facebook\.com/messages(?:/|$|\?)'
}
try {
 $windows=@(Get-Process -Name brave -ErrorAction SilentlyContinue | Where-Object {$_.MainWindowHandle -ne 0 -and $_.Path -eq $env:NEXA_VERIFIED_BROWSER})
 if($windows.Count -ne 1){exit 11}
 $proc=$windows[0]
 $hwnd=$proc.MainWindowHandle
 Read-Frame $proc
 if($address.Count -ne 1 -or $total -eq 0 -or $visited -gt 700){exit 12}
 $before=$total
 $matchesForSite=if($env:NEXA_SITE -eq 'youtube'){@($yt)}else{@($mes)}
 $tabs=@($matchesForSite | Where-Object {$null -ne $_})
 $selected=@($tabs|Where-Object {Test-Selected $_})
 $status='CURRENT'
 if($env:NEXA_OP -eq 'verify'){
    $status='OPENED'
 }elseif($selected.Count -eq 0 -or !(Test-Destination)){
    if($tabs.Count -eq 0){exit 10}
    if($tabs.Count -ne 1 -or $selected.Count -ne 0){exit 13}
    if($proc.HasExited -or $proc.MainWindowHandle -ne $hwnd){exit 14}
    $tabs[0].GetCurrentPattern([Windows.Automation.SelectionItemPattern]::Pattern).Select()
    $status='SELECTED'
 }
 for($i=0;$i -lt 12;$i++){
    Start-Sleep -Milliseconds 330
    if($proc.HasExited -or $proc.MainWindowHandle -ne $hwnd){exit 14}
    Read-Frame $proc
    if($env:NEXA_SITE -eq 'youtube'){$tabs=@($yt)}else{$tabs=@($mes)}
    if((Test-Destination) -and @($tabs|Where-Object {Test-Selected $_}).Count -eq 1){
       if($status -ne 'OPENED' -and $before -ne $total){exit 15}
       Write-Output "$status $before $total"
       exit 0
    }
 }
 exit 16
} catch {exit 17}
