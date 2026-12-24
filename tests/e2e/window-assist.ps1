# Opt-in Windows smoke test. Owns only its fixture windows. Run from the worktree root.
$ErrorActionPreference='Stop'
$fixture=@'
Add-Type -AssemblyName PresentationFramework
$w=New-Object System.Windows.Window
$w.Width=320;$w.Height=200;$w.Title='NEXA UIA fixture';$w.ShowActivated=$false
$tabs=New-Object System.Windows.Controls.TabControl
foreach($id in 'A','B'){
    $t=New-Object System.Windows.Controls.TabItem
    $t.Header="Fixture $id"
    $list=New-Object System.Windows.Controls.ListBox
    $list.Height=110
    $list.ItemsSource=(1..150)
    $t.Content=$list
    [void]$tabs.Items.Add($t)
}
$stack=[System.Windows.Controls.StackPanel]::new()
$stack.Children.Add([System.Windows.Controls.Button]::new())|Out-Null
$stack.Children.Add([System.Windows.Controls.TextBox]::new())|Out-Null
$stack.Children.Add([System.Windows.Controls.PasswordBox]::new())|Out-Null
$rich=[System.Windows.Controls.RichTextBox]::new()
$rich.Height=48
$stack.Children.Add($rich)|Out-Null
if($env:MULTI -eq '1'){$stack.Children.Add([System.Windows.Controls.RichTextBox]::new())|Out-Null}
$tabs.Items[0].Content=$stack
$w.Content=$tabs
$w.Add_ContentRendered({
    $h=[System.Windows.Interop.WindowInteropHelper]::new($w)
    [IO.File]::WriteAllText($env:TEST_HOST,$h.Handle.ToString())
})
$timer=New-Object System.Windows.Threading.DispatcherTimer
$timer.Interval=[TimeSpan]::FromMilliseconds(250)
$timer.Add_Tick({if((Test-Path ($env:TEST_HOST+'.done')) -or ([DateTime]::Now -gt $limit)){$w.Close()}})
$limit=[DateTime]::Now.AddSeconds(120);$timer.Start()
[void]$w.ShowDialog()
'@
$body=Get-Content -Raw -LiteralPath 'jarvis-agent/src/main/resources/window-pattern.ps1'
$shell="$env:SystemRoot/System32/WindowsPowerShell/v1.0/powershell.exe"
function Invoke-FixtureTest([string] $multiple) {
    $env:MULTI=$multiple
    $env:TEST_HOST=Join-Path $env:TEMP ("nexa-uia-"+[guid]::NewGuid()+".txt")
    $app=Start-Process -FilePath $shell -ArgumentList @('-NoProfile','-STA','-NonInteractive','-EncodedCommand',[Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($fixture))) -WindowStyle Hidden -PassThru
    try {
        for($i=0;$i -lt 60 -and !(Test-Path $env:TEST_HOST);$i++){Start-Sleep -Milliseconds 100}
        $env:NEXA_WINDOW=[IO.File]::ReadAllText($env:TEST_HOST)
        $env:NEXA_WINDOW_PID=$app.Id
        foreach ($action in 'inspect','focus_editor','type') {
            if ($app.HasExited) {throw 'Fixture exited'}
            $env:NEXA_WINDOW_ACTION=$action
            $response='apply' | & $shell -NoProfile -NonInteractive -Command $body
            $status=$LASTEXITCODE
            Write-Output "multiple=$multiple action=$action receipt=$response exit=$status"
            if($action -eq 'inspect'){
                $docs=1+[int]$multiple
                if($status -ne 0 -or $response -ne "R1,1,$docs,2,0"){throw 'unexpected counts'}
            } elseif ($action -eq 'type') {
                if($status -ne 2){throw 'unsupported action'}
            } elseif ($multiple -eq '1') {
                if($status -ne 3){throw 'ambiguous target'}
            } elseif ($status -ne 0 -or $response -ne 'R1,1,1,2,1') {throw 'focus not verified'}
        }
        $selector=Get-Content -Raw -LiteralPath 'jarvis-agent/src/main/resources/select-browser-tab.ps1'
        $env:JARVIS_TAB_WINDOWS="$env:NEXA_WINDOW,$env:NEXA_WINDOW_PID"
        foreach($query in 'Fixture','missing','Fixture B') {
            $env:JARVIS_TAB_QUERY=$query
            $response='select' | & $shell -NoProfile -NonInteractive -Command $selector
            $status=$LASTEXITCODE
            if($query -eq 'Fixture' -and ($status -ne 4 -or $response)){throw 'ambiguous tabs must not select'}
            if($query -eq 'missing' -and ($status -ne 3 -or $response)){throw 'missing tab'}
            if($query -eq 'Fixture B' -and ($status -ne 0 -or $response -ne $env:NEXA_WINDOW)){throw "unique tab exit=$status"}
        }
        foreach($action in 'scroll_down','scroll_up','tab_previous','tab_next') {
            $env:NEXA_WINDOW_ACTION=$action
            $response='apply' | & $shell -NoProfile -NonInteractive -Command $body
            if($LASTEXITCODE -ne 0 -or $response -ne 'R'){throw "UIA $action failed exit=$LASTEXITCODE"}
        }
        Write-Output 'PASS ambiguous, absent and unique UIA tab, scroll and adjacent tabs'
    } finally {
        [IO.File]::WriteAllText(($env:TEST_HOST+'.done'),'1')
        [void]$app.WaitForExit(1500)
    }
}
Invoke-FixtureTest '0'
Invoke-FixtureTest '1'
