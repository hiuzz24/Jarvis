$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$tabItems = [System.Windows.Automation.PropertyCondition]::new(
    [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
    [System.Windows.Automation.ControlType]::TabItem
)
function Find-UniqueTab {
$match = $null
foreach ($candidate in ($env:JARVIS_TAB_WINDOWS -split ';')) {
    $hwnd, $browserPid = $candidate -split ',', 2
    try {
        $window = [System.Windows.Automation.AutomationElement]::FromHandle([IntPtr][long]$hwnd)
        if ($window.Current.ProcessId -ne [int]$browserPid) { continue }
        foreach ($tab in $window.FindAll([System.Windows.Automation.TreeScope]::Descendants, $tabItems)) {
            $parent = [System.Windows.Automation.TreeWalker]::ControlViewWalker.GetParent($tab)
            while ($null -ne $parent -and $parent.Current.ControlType -ne [System.Windows.Automation.ControlType]::Window) {
                if ($parent.Current.ControlType -eq [System.Windows.Automation.ControlType]::Document) { break }
                $parent = [System.Windows.Automation.TreeWalker]::ControlViewWalker.GetParent($parent)
            }
            if ($null -eq $parent -or $parent.Current.NativeWindowHandle -ne [long]$hwnd) { continue }
            if ($tab.Current.Name.IndexOf($env:JARVIS_TAB_QUERY, [StringComparison]::OrdinalIgnoreCase) -lt 0) { continue }
            $pattern = $null
            if (!$tab.TryGetCurrentPattern([System.Windows.Automation.SelectionItemPattern]::Pattern, [ref]$pattern)) { continue }
            $state = $tab.Current
            if ($state.ProcessId -ne [int]$browserPid -or !$state.IsEnabled -or $state.IsPassword) { continue }
            if ($null -ne $match) { exit 4 }
            $match = @{handle=$hwnd; element=$tab; name=$state.Name; pattern=$pattern}
        }
    } catch [System.Windows.Automation.ElementNotAvailableException] {
        exit 4
    }
}
return $match
}
$before = Find-UniqueTab
if (!$before) { exit 3 }
[Console]::WriteLine($before.handle)
if ([Console]::ReadLine() -cne 'select') { exit 2 }
$target = Find-UniqueTab
if (!$target -or $target.handle -ne $before.handle -or $target.name -cne $before.name -or
    !$target.element.Equals($before.element)) { exit 4 }
$target.pattern.Select()
for ($i=0; $i -lt 10; $i++) {
    if ($target.pattern.Current.IsSelected -and $target.element.Current.Name -ceq $target.name) { exit 0 }
    Start-Sleep -Milliseconds 40
}
exit 4
