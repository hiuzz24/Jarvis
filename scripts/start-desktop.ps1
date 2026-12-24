# Launch the installed desktop shell; it starts its own Server/Agent.
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$desktopExe = Join-Path $projectRoot '.local\desktop-argon-installed\JARVIS.exe'
if (-not (Test-Path -LiteralPath $desktopExe -PathType Leaf)) {
    throw 'NEXA Desktop is missing. Restore the installed app; the standalone web version has been retired.'
}
$resolvedExe = (Resolve-Path -LiteralPath $desktopExe).Path
$projectPrefix = (Resolve-Path -LiteralPath $projectRoot).Path.TrimEnd('\') + '\'
if (-not $resolvedExe.StartsWith($projectPrefix, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Desktop executable must be inside the NEXA workspace.'
}
$running = @(Get-CimInstance Win32_Process -Filter "Name='JARVIS.exe'" |
    Where-Object { $_.ExecutablePath -and [string]::Equals($_.ExecutablePath, $resolvedExe, [StringComparison]::OrdinalIgnoreCase) })
if (-not $running.Count) {
    Start-Process -FilePath $resolvedExe -WorkingDirectory $projectRoot -WindowStyle Hidden | Out-Null
}
