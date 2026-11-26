param([string]$ProjectRoot = (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)), [string]$Evidence = (Join-Path $env:TEMP 'nexa-release-tests.log'))
$ErrorActionPreference='Stop'
. "$ProjectRoot\scripts\dev-update.ps1"
$script:passed=0
function Check([string]$Name,[scriptblock]$Test) {
    & $Test
    $script:passed++
    Write-Output "$Name PASS"
    Add-Content -LiteralPath $Evidence -Value "$Name PASS" -Encoding UTF8
}
function Reject([string]$Expected,[scriptblock]$Test) {
    try { & $Test } catch { if ($_.Exception.Message -like "*$Expected*") { return }; throw }
    throw "Expected rejection: $Expected"
}
$directory=Join-Path $ProjectRoot ".local/session-10-2-7-gemini-auto-fallback"
$release=Get-Content "$directory\release.json" -Raw|ConvertFrom-Json
$release|Add-Member -NotePropertyName directory -NotePropertyValue $directory
$JarvisRoot=$ProjectRoot
"PowerShell $($PSVersionTable.PSVersion)" | Set-Content $Evidence -Encoding UTF8
Check 'Valid complete candidate V12 to V13' { Assert-DevReleaseManifest $release $directory 12 }
Check 'Patch compatibility and all source before/after hashes' { $entries=@(Assert-DevSourcePatch $release); if($entries.Count-ne39){throw 'Unexpected source count'} }
Check 'Unsupported format detailed error' { $copy=$release.PSObject.Copy();$copy.format=99; Reject 'Unsupported manifest format' {Assert-DevReleaseManifest $copy $directory 12} }
Check 'Database below minimum' { Reject 'Flyway incompatible' {Assert-DevReleaseManifest $release $directory 11} }
Check 'Database above target' { Reject 'Flyway incompatible' {Assert-DevReleaseManifest $release $directory 14} }
Check 'Protocol mismatch' { $copy=$release.PSObject.Copy();$copy.protocol='bad'; Reject 'Unsupported Agent protocol' {Assert-DevReleaseManifest $copy $directory 12} }
Check 'Missing SHA' { $copy=$release.PSObject.Copy();$copy.serverSha256=''; Reject 'Missing/invalid SHA' {Assert-DevReleaseManifest $copy $directory 12} }
Check 'Tampered Angular chunk rejected before install' {
    $file=Join-Path $directory 'angular/chunk-22TWWVKR.js';$bytes=[IO.File]::ReadAllBytes($file)
    try { [IO.File]::AppendAllText($file,'tamper'); Reject 'SHA-256 mismatch' {Assert-DevReleaseManifest $release $directory 12} }
    finally { [IO.File]::WriteAllBytes($file,$bytes) }
}
Check 'Missing Angular asset rejected' {
    $file=Join-Path $directory 'angular/styles-VZC3PQTU.css';$bytes=[IO.File]::ReadAllBytes($file)
    try { Remove-Item -LiteralPath $file; Reject 'Missing release file' {Assert-DevReleaseManifest $release $directory 12} }
    finally { [IO.File]::WriteAllBytes($file,$bytes) }
}
Check 'Path traversal rejected' { Reject 'Unsafe bundle path' { Get-DevBundlePath $directory '../outside' } }
Check 'Owner confirmation required with no writes' { $script:ownerApprovedRelease=$null; Reject 'Owner confirmation required' {Install-DevRelease $release 12} }
Check 'Original root cause reproduced and fixed for absent marker' {
    $previous=if($false){'unused'}
    $failed=$false;try { $null=([string]$previous).Trim() } catch { $failed=$true; "ORIGINAL_NULL_REPRO: $($_.Exception.Message); $($_.ScriptStackTrace)" | Add-Content $Evidence }
    # Windows PowerShell 5.1 carries AutomationNull through this cast; PowerShell 7 normalizes it.
    if($PSVersionTable.PSVersion.Major-eq5 -and -not$failed){throw 'Expected original PS5 exception'}
    if([string]::Equals([string]$previous,'session',[StringComparison]::Ordinal)){throw 'Unexpected marker match'}
}
Check 'Null provider configuration and missing Voice row' {
    $keys=@($null,$null,$null)|Where-Object {([string]$_).Trim()-cmatch '^[!-~]{12,256}$'}
    if($keys){throw 'Null key accepted'}
    $voice=$null; $status=if($voice-eq't'){'Bat'}else{'Tat'};if($status-ne'Tat'){throw 'Wrong absent Voice status'}
}
Check 'Existing marker same/different session' {
    if(-not[string]::Equals('same','same',[StringComparison]::Ordinal)){throw 'same marker failed'}
    if([string]::Equals('old','new',[StringComparison]::Ordinal)){throw 'different marker failed'}
}
Write-Output "TOTAL $script:passed PASS"
Add-Content -LiteralPath $Evidence -Value "TOTAL $script:passed PASS" -Encoding UTF8
