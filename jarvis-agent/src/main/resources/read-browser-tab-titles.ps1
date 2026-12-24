$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$walker = [System.Windows.Automation.TreeWalker]::ControlViewWalker
$types = [System.Windows.Automation.ControlType]
$names = [System.Collections.Generic.List[string]]::new()
$visited = 0

foreach ($candidate in ($env:JARVIS_TAB_WINDOWS -split ';')) {
    if ($visited -ge 512 -or $names.Count -ge 8) { break }
    $hwnd, $browserPid = $candidate -split ',', 2
    try {
        $window = [System.Windows.Automation.AutomationElement]::FromHandle([IntPtr][long]$hwnd)
        if ($window.Current.ProcessId -ne [int]$browserPid) { continue }
        $stack = [System.Collections.Generic.Stack[System.Windows.Automation.AutomationElement]]::new()
        $first = $walker.GetFirstChild($window)
        if ($null -ne $first) { $stack.Push($first) }
        while ($stack.Count -gt 0 -and $visited -lt 512 -and $names.Count -lt 8) {
            $item = $stack.Pop()
            $visited++
            $sibling = $walker.GetNextSibling($item)
            if ($null -ne $sibling) { $stack.Push($sibling) }
            $current = $item.Current
            if ($current.ProcessId -ne [int]$browserPid -or $current.ControlType -in @($types::Document, $types::Window)) {
                continue
            }
            if ($current.ControlType -eq $types::TabItem) {
                $parent = $walker.GetParent($item)
                if ($null -eq $parent -or $parent.Current.ControlType -ne $types::Tab) { continue }
                $name = [string]$current.Name
                if ($name.Length -gt 120) { $name = '[hidden]' }
                if ($name.Length -gt 0) { $names.Add($name) }
                continue
            }
            $child = $walker.GetFirstChild($item)
            if ($null -ne $child) { $stack.Push($child) }
        }
    } catch [System.Windows.Automation.ElementNotAvailableException] {
        continue
    }
}
[Console]::WriteLine((ConvertTo-Json -InputObject $names.ToArray() -Compress))
