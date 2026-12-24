$ErrorActionPreference='Stop'
Add-Type -AssemblyName UIAutomationClient,UIAutomationTypes
$handle=[IntPtr][long]$env:NEXA_WINDOW
$ownerId=[int]$env:NEXA_WINDOW_PID
$action=$env:NEXA_WINDOW_ACTION
if ($action -cnotin 'scroll_up','scroll_down','tab_previous','tab_next','inspect','focus_editor') { exit 2 }
$root=[System.Windows.Automation.AutomationElement]::FromHandle($handle)
function Test-Target {
    $now=$root.Current
    if ($now.ProcessId -ne $ownerId -or $now.IsOffscreen -or !$now.IsEnabled -or
        $now.NativeWindowHandle -ne $handle.ToInt64()) { exit 3 }
}
function Get-Controls($property) {
    $condition=[System.Windows.Automation.PropertyCondition]::new($property,$true)
    $found=$root.FindAll([System.Windows.Automation.TreeScope]::Descendants,$condition)
    foreach ($item in $found) {
        $v=$item.Current
        if ($v.ProcessId -eq $ownerId -and !$v.IsOffscreen -and $v.IsEnabled -and !$v.IsPassword) { $item }
    }
}
function Get-Overview {
    Test-Target
    $ae=[System.Windows.Automation.AutomationElement]
    $ct=[System.Windows.Automation.ControlType]
    $filters=foreach ($kind in @($ct::Button,$ct::Edit,$ct::Document,$ct::TabItem)) {
        [System.Windows.Automation.PropertyCondition]::new($ae::ControlTypeProperty,$kind)
    }
    $condition=[System.Windows.Automation.OrCondition]::new([System.Windows.Automation.Condition[]]$filters)
    $items=$root.FindAll([System.Windows.Automation.TreeScope]::Descendants,$condition)
    if ($items.Count -gt 999) { exit 3 }
    $summary=@{buttons=0; inputs=0; documents=0; tabs=0; editor=$null; selected=$null}
    foreach ($item in $items) {
        $v=$item.Current
        if ($v.ProcessId -ne $ownerId -or $v.IsOffscreen -or !$v.IsEnabled -or $v.IsPassword) { continue }
        if ($v.ControlType -eq $ct::Button) { $summary.buttons++ }
        if ($v.ControlType -eq $ct::Edit) { $summary.inputs++ }
        if ($v.ControlType -eq $ct::TabItem) {
            $summary.tabs++
            if ($action -eq 'inspect') {
                $tab=$item.GetCurrentPattern([System.Windows.Automation.SelectionItemPattern]::Pattern)
                if ($tab.Current.IsSelected) {
                    if ($null -ne $summary.selected) { exit 3 }
                    $summary.selected=$item
                }
            }
        }
        if ($v.ControlType -eq $ct::Document) {
            $summary.documents++
            if ($v.IsKeyboardFocusable) { $summary.editor=$item }
        }
    }
    if ($action -eq 'inspect' -and ($summary.tabs -gt 0 -or $env:NEXA_REQUIRE_TAB -eq '1') -and !$summary.selected) { exit 3 }
    return $summary
}
if ($action -in 'inspect','focus_editor') {
    $before=Get-Overview
    if ($action -eq 'focus_editor' -and ($before.documents -ne 1 -or !$before.editor)) { exit 3 }
    [Console]::Write('R')
    if ([Console]::ReadLine() -cne 'apply') { exit 2 }
    $after=Get-Overview
    if ($action -eq 'inspect' -and ($before.tabs -ne $after.tabs -or
        ($before.selected -and !$before.selected.Equals($after.selected)))) { exit 3 }
    if ($action -eq 'focus_editor') {
        if ($after.documents -ne 1 -or !$after.editor -or !$before.editor.Equals($after.editor)) { exit 3 }
        Test-Target
        $after.editor.SetFocus()
        for ($i=0;$i -lt 10 -and !$after.editor.Current.HasKeyboardFocus;$i++) {
            Start-Sleep -Milliseconds 50
        }
        $after=Get-Overview
        if ($after.documents -ne 1 -or !$after.editor -or !$before.editor.Equals($after.editor)) { exit 3 }
    }
    Test-Target
    $focused=[int]($after.documents -eq 1 -and $null -ne $after.editor -and $after.editor.Current.HasKeyboardFocus)
    if ($action -eq 'focus_editor' -and !$focused) { exit 4 }
    [Console]::WriteLine((@($after.buttons,$after.inputs,$after.documents,$after.tabs,$focused) -join ','))
    exit 0
}
function Get-Target {
    Test-Target
    if ($action.StartsWith('scroll_')) {
        $items=@(Get-Controls ([System.Windows.Automation.AutomationElement]::IsScrollPatternAvailableProperty) |
            Where-Object { $_.GetCurrentPattern([System.Windows.Automation.ScrollPattern]::Pattern).Current.VerticallyScrollable })
        if ($items.Count -ne 1) { exit 3 }
        return $items[0]
    }
    $tabs=@(Get-Controls ([System.Windows.Automation.AutomationElement]::IsSelectionItemPatternAvailableProperty) |
        Where-Object { $_.Current.ControlType -eq [System.Windows.Automation.ControlType]::TabItem })
    if ($tabs.Count -lt 2) { exit 3 }
    $index=-1
    for ($i=0;$i -lt $tabs.Count;$i++) {
        $item=$tabs[$i].GetCurrentPattern([System.Windows.Automation.SelectionItemPattern]::Pattern).Current
        if (!$item.SelectionContainer) { exit 3 }
        if ($i -eq 0) { $group=$item.SelectionContainer }
        if (!$group.Equals($item.SelectionContainer)) { exit 3 }
        if ($item.IsSelected) {
            if ($index -ge 0) { exit 3 }
            $index=$i
        }
    }
    if ($index -lt 0) { exit 3 }
    if ($action -eq 'tab_next') { $index++ } else { $index-- }
    if ($index -lt 0 -or $index -ge $tabs.Count) { exit 3 }
    return $tabs[$index]
}
$target=Get-Target
[Console]::Write('R')
if ([Console]::ReadLine() -cne 'apply') { exit 2 }
if (!$target.Equals((Get-Target))) { exit 3 }
if ($action.StartsWith('scroll_')) {
    $pattern=$target.GetCurrentPattern([System.Windows.Automation.ScrollPattern]::Pattern)
    $before=$pattern.Current.VerticalScrollPercent
    if ($before -lt 0 -or $before -gt 100) { exit 3 }
    $direction=if ($action -eq 'scroll_down') {'SmallIncrement'} else {'SmallDecrement'}
    Test-Target
    $pattern.Scroll('NoAmount',$direction)
    for ($i=0;$i -lt 10;$i++) {
        $after=$pattern.Current.VerticalScrollPercent
        if ($after -ge 0 -and (($action -eq 'scroll_down' -and $after -gt $before) -or
            ($action -eq 'scroll_up' -and $after -lt $before))) {
            if (!$target.Equals((Get-Target))) { exit 4 }
            exit 0
        }
        Start-Sleep -Milliseconds 50
    }
} else {
    $pattern=$target.GetCurrentPattern([System.Windows.Automation.SelectionItemPattern]::Pattern)
    Test-Target
    $container=$pattern.Current.SelectionContainer
    if (!$container) { exit 3 }
    $pattern.Select()
    for ($i=0;$i -lt 10;$i++) {
        if ($pattern.Current.IsSelected) {
            Test-Target
            $state=$target.Current
            if ($state.ProcessId -ne $ownerId -or !$state.IsEnabled -or $state.IsOffscreen -or
                $state.IsPassword -or !$container.Equals($pattern.Current.SelectionContainer)) { exit 4 }
            exit 0
        }
        Start-Sleep -Milliseconds 50
    }
}
exit 4
