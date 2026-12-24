$ErrorActionPreference = 'Stop'
$panel = @(Get-CimInstance -Namespace root/wmi -ClassName WmiMonitorBrightness | Where-Object Active)
if ($panel.Count -ne 1) { exit 3 }
$method = @(Get-CimInstance -Namespace root/wmi -ClassName WmiMonitorBrightnessMethods |
    Where-Object { $_.Active -and $_.InstanceName -ceq $panel[0].InstanceName })
if ($method.Count -ne 1) { exit 3 }
$delta = [int]$env:NEXA_BRIGHTNESS_DELTA
if ($delta -eq 0 -or [Math]::Abs($delta) -gt 100) { exit 2 }
$target = [byte][Math]::Min(100, [Math]::Max(0, [int]$panel[0].CurrentBrightness + $delta))
[Console]::Write('R')
if ([Console]::ReadLine() -cne 'apply') { exit 2 }
$result = Invoke-CimMethod -InputObject $method[0] -MethodName WmiSetBrightness -Arguments @{ Timeout = [uint32]0; Brightness = $target }
if ($result.ReturnValue -ne 0) { exit 2 }
for ($attempt = 0; $attempt -lt 8; $attempt++) {
    $current = Get-CimInstance -InputObject $panel[0]
    if ([int]$current.CurrentBrightness -eq $target) {
        [Console]::WriteLine([int]$current.CurrentBrightness)
        exit 0
    }
    Start-Sleep -Milliseconds 100
}
exit 2
