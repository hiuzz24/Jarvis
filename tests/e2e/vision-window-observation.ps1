# Read only the synthetic WPF window created by this process. No input or desktop capture.
$ErrorActionPreference='Stop'
$shell="$env:SystemRoot/System32/WindowsPowerShell/v1.0/powershell.exe"
$body=Get-Content -Raw -LiteralPath 'jarvis-agent/src/main/resources/window-pattern.ps1'
$fixture=@'
Add-Type -AssemblyName PresentationFramework
$window=New-Object System.Windows.Window
$window.Width=320; $window.Height=180; $window.ShowActivated=$false
$window.Title='NEXA Vision fixture'
$tabs=New-Object System.Windows.Controls.TabControl
foreach($id in 'A','B') {
    $tab=New-Object System.Windows.Controls.TabItem
    $tab.Header="Fixture $id"
    $button=New-Object System.Windows.Controls.Button
    $button.Content='GO'
    $button.Background=[System.Windows.Media.Brushes]::Green
    $tab.Content=$button
    [void]$tabs.Items.Add($tab)
}
$window.Content=$tabs
$window.Add_ContentRendered({
    $handle=[System.Windows.Interop.WindowInteropHelper]::new($window)
    [Console]::WriteLine($handle.Handle.ToString())
})
$timer=New-Object System.Windows.Threading.DispatcherTimer
$timer.Interval=[TimeSpan]::FromMilliseconds(50)
$limit=[DateTime]::Now.AddSeconds(25)
$timer.Add_Tick({
    if($change.WaitOne(0)) {
        $tabs.SelectedIndex=1
        [Console]::WriteLine('changed')
    }
    if($stop.WaitOne(0) -or [DateTime]::Now -gt $limit){$window.Close()}
})
$change=[Threading.EventWaitHandle]::OpenExisting($env:VISION_FIXTURE+'-change')
$stop=[Threading.EventWaitHandle]::OpenExisting($env:VISION_FIXTURE+'-stop')
$timer.Start()
[void]$window.ShowDialog()
'@
function Start-FixtureProcess([string]$scriptText) {
    $info=[Diagnostics.ProcessStartInfo]::new()
    $info.FileName=$shell
    $info.Arguments='-NoProfile -STA -NonInteractive -EncodedCommand '+[Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes("`$ProgressPreference='SilentlyContinue'`n"+$scriptText))
    $info.UseShellExecute=$false
    $info.CreateNoWindow=$true
    $info.RedirectStandardInput=$true
    $info.RedirectStandardOutput=$true
    $info.EnvironmentVariables['VISION_FIXTURE']=$name
    if($scriptText -eq $body){
        $info.EnvironmentVariables['NEXA_WINDOW']=$hwnd
        $info.EnvironmentVariables['NEXA_WINDOW_PID']=[string]$app.Id
        $info.EnvironmentVariables['NEXA_REQUIRE_TAB']='1'
        $info.EnvironmentVariables['NEXA_WINDOW_ACTION']='inspect'
    }
    [Diagnostics.Process]::Start($info)
}
function Read-FixtureLine($process) {
    $line=$process.StandardOutput.ReadLineAsync()
    if(!$line.Wait(8000)){throw 'fixture timeout'}
    $line.Result
}
$name='NEXA-Vision-'+[guid]::NewGuid()
$change=[Threading.EventWaitHandle]::new($false,'AutoReset',$name+'-change')
$stop=[Threading.EventWaitHandle]::new($false,'AutoReset',$name+'-stop')
$app=Start-FixtureProcess $fixture
try {
    $hwnd=Read-FixtureLine $app
    if(!$hwnd -or [long]$hwnd -eq 0){throw 'missing fixture handle'}
    foreach($switchTab in $false,$true) {
        $probe=Start-FixtureProcess $body
        try {
            $buffer=[char[]]::new(1)
            $ready=$probe.StandardOutput.ReadAsync($buffer,0,1)
            if(!$ready.Wait(7000) -or $buffer[0] -cne 'R'){throw 'inspection failed to start'}
            if($switchTab) {
                [void]$change.Set()
                if((Read-FixtureLine $app) -cne 'changed'){throw 'fixture failed to switch'}
            }
            $probe.StandardInput.WriteLine('apply')
            if(!$probe.WaitForExit(7000)){throw 'inspection timeout'}
            $result=$probe.StandardOutput.ReadToEnd().Trim()
            if($switchTab){
                if($probe.ExitCode -ne 3 -or $result){throw 'accepted changed tab'}
            } elseif($probe.ExitCode -ne 0 -or $result -cne '1,0,0,2,0'){throw 'unexpected stable receipt'}
            Write-Output "PASS UIA inspect switchTab=$switchTab"
        } finally {
            if(!$probe.HasExited){$probe.Kill()}
            $probe.Dispose()
        }
    }
} finally {
    [void]$stop.Set()
    if(!$app.WaitForExit(4000)){$app.Kill()}
    $app.Dispose()
    $change.Dispose()
    $stop.Dispose()
}
