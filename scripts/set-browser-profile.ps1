param(
    [Parameter(Mandatory=$true)][ValidateSet('brave','edge','chrome')][string]$Browser,
    [ValidatePattern('^(Default|Profile [0-9]{1,6})$')][string]$Profile,
    [switch]$Reset
)
$ErrorActionPreference='Stop'
$Browser=$Browser.ToLowerInvariant()
$dataRoots=@{brave='BraveSoftware/Brave-Browser/User Data';edge='Microsoft/Edge/User Data';chrome='Google/Chrome/User Data'}
$root=Join-Path $env:LOCALAPPDATA $dataRoots[$Browser]
$known=@(Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue |
    Where-Object {$_.Name -cmatch '^(Default|Profile [0-9]{1,6})$' -and
        -not ($_.Attributes -band [IO.FileAttributes]::ReparsePoint) -and
        (Test-Path -LiteralPath (Join-Path $_.FullName 'Preferences') -PathType Leaf)} |
    Select-Object -ExpandProperty Name)
if ($Reset -and $Profile) { throw 'Use either -Profile or -Reset.' }
if (-not $Profile -and -not $Reset) { $known; return }
if ($Profile -and $Profile -cnotin $known) { throw 'The selected profile directory is not an existing browser profile.' }
$state=if ($env:JARVIS_AGENT_STATE_DIR) {$env:JARVIS_AGENT_STATE_DIR} else {Join-Path $env:LOCALAPPDATA 'JARVIS'}
$file=Join-Path $state 'browser-profiles.properties'
$settings=@{}
if(Test-Path -LiteralPath $file -PathType Leaf) {
    foreach($line in Get-Content -LiteralPath $file) {
        if($line -cmatch '^(brave|edge|chrome)=(Default|Profile [0-9]{1,6})$') {$settings[$Matches[1]]=$Matches[2]}
    }
}
if($Reset) {$settings.Remove($Browser)} else {$settings[$Browser]=$Profile}
New-Item -ItemType Directory -Force -Path $state | Out-Null
$temp=Join-Path $state ('browser-profiles.'+[Guid]::NewGuid().ToString('N')+'.tmp')
$lines=@($settings.Keys | Sort-Object | ForEach-Object {"$_=$($settings[$_])"})
[IO.File]::WriteAllLines($temp,[string[]]$lines,[Text.UTF8Encoding]::new($false))
try {
    if(Test-Path -LiteralPath $file) {[IO.File]::Replace($temp,$file,($temp+'.bak'))} else {[IO.File]::Move($temp,$file)}
} finally { foreach($path in @($temp,($temp+'.bak'))) {if(Test-Path -LiteralPath $path) {Remove-Item -LiteralPath $path}} }
Write-Output 'Preference saved for native launches.'
