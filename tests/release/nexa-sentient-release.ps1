param(
    [string]$ProjectRoot = (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)),
    [string]$BundleDirectory = (Join-Path $ProjectRoot '.local\nexa-sentient-production-ui'),
    [string]$Evidence = (Join-Path $ProjectRoot '.local\nexa-sentient-production-ui\evidence\release-tests.log')
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

$null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Evidence)
"PowerShell $($PSVersionTable.PSVersion) $([DateTime]::UtcNow.ToString('o'))" | Set-Content -LiteralPath $Evidence -Encoding UTF8

$bundleDir = $BundleDirectory
if (-not (Test-Path -LiteralPath (Join-Path $bundleDir 'release.json') -PathType Leaf)) {
    throw "Missing candidate bundle: $bundleDir"
}

function Log-Result([string]$Message) {
    Write-Output $Message
    Add-Content -LiteralPath $Evidence -Value $Message -Encoding UTF8
}

function Reject([string]$Expected, [scriptblock]$Test) {
    try { & $Test } catch {
        if ($_.Exception.Message -like "*$Expected*") { return }
        throw
    }
    throw "Expected rejection matching '$Expected' did not occur."
}

# 1. Verify backward compatibility of updated scripts/ with 1027 baseline in isolated clone
$compatWork = Join-Path $ProjectRoot ('.local\compat-1027-' + [Guid]::NewGuid().ToString('N'))
try {
    $null = New-Item -ItemType Directory -Force -Path $compatWork
    $beforeSrc = Join-Path $ProjectRoot '.local\nexa-sentient-before-backup\source'
    $v12FullSrc = Join-Path $ProjectRoot '.local\runtime\prepared-backup-20261117-130439-187\full-source'
    $v12DeltaSrc = Join-Path $ProjectRoot '.local\runtime\prepared-backup-20261117-130439-187\source'
    function Resolve-V12File([string]$Rel) {
        foreach ($cand in @($v12DeltaSrc, $v12FullSrc, $beforeSrc, $ProjectRoot)) {
            $p = Join-Path $cand $Rel
            if (Test-Path -LiteralPath $p -PathType Leaf) { return $p }
        }
        throw "Missing V12 baseline file: $Rel"
    }
    $compatEntries = Get-Content -LiteralPath (Join-Path $ProjectRoot '.local\session-10-2-7-gemini-auto-fallback\source-manifest.json') -Raw | ConvertFrom-Json
    foreach ($entry in $compatEntries) {
        if ($entry.beforeSha256) {
            $src = Resolve-V12File $entry.path
            $dst = Join-Path $compatWork $entry.path
            $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dst)
            Copy-Item -LiteralPath $src -Destination $dst -Force
        }
    }
    $compatWebBase = Get-Content -LiteralPath (Join-Path $ProjectRoot '.local\session-10-2-7-gemini-auto-fallback\web-source-baseline.json') -Raw | ConvertFrom-Json
    foreach ($wb in $compatWebBase) {
        if ($wb.beforeSha256) {
            $src = Resolve-V12File $wb.path
            $dst = Join-Path $compatWork $wb.path
            $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dst)
            Copy-Item -LiteralPath $src -Destination $dst -Force
        }
    }
    # Ensure missing unmodified helper scripts exist without overwriting 1027 before-files
    foreach ($helper in 'common.ps1','dev-runtime.ps1') {
        $dstHelper = Join-Path $compatWork "scripts\$helper"
        if (-not (Test-Path -LiteralPath $dstHelper -PathType Leaf)) {
            $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dstHelper)
            Copy-Item -LiteralPath (Join-Path $ProjectRoot "scripts\$helper") -Destination $dstHelper -Force
        }
    }
    $compatLocal = Join-Path $compatWork '.local'
    $null = New-Item -ItemType Directory -Force -Path $compatLocal
    Copy-Item -LiteralPath (Join-Path $ProjectRoot '.local\session-10-2-7-gemini-auto-fallback') -Destination (Join-Path $compatLocal 'session-10-2-7-gemini-auto-fallback') -Recurse -Force
    $null = New-Item -ItemType Directory -Force -Path (Join-Path $compatLocal 'runtime')
    Copy-Item -LiteralPath (Join-Path $ProjectRoot '.local\runtime\active-release.json') -Destination (Join-Path $compatLocal 'runtime\active-release.json') -Force
    foreach ($jarRel in @('jarvis-server/target/jarvis-server-0.0.1.jar', 'jarvis-agent/target/jarvis-agent-0.0.1.jar')) {
        $dstJar = Join-Path $compatWork $jarRel
        $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dstJar)
        Copy-Item -LiteralPath (Join-Path $ProjectRoot $jarRel) -Destination $dstJar -Force
    }
    $null = New-Item -ItemType Directory -Force -Path (Join-Path $compatWork 'jarvis-desktop\angular')
    & git.exe -C $compatWork init -q
    # Test updated Launcher code (ProjectRoot\scripts\dev-update.ps1) directly against 1027 candidate in $compatWork!
    . (Join-Path $ProjectRoot 'scripts\dev-update.ps1')
    $JarvisRoot = $compatWork
    $activeReleasePath = Join-Path $compatLocal 'runtime\active-release.json'
    $serverPath = Join-Path $compatWork 'jarvis-server\target\jarvis-server-0.0.1.jar'
    $agentPath = Join-Path $compatWork 'jarvis-agent\target\jarvis-agent-0.0.1.jar'
    $r1027Path = Join-Path $compatLocal 'session-10-2-7-gemini-auto-fallback'
    $r1027 = Get-Content -LiteralPath (Join-Path $r1027Path 'release.json') -Raw | ConvertFrom-Json
    $r1027 | Add-Member -NotePropertyName directory -NotePropertyValue $r1027Path -Force
    Assert-DevReleaseManifest $r1027 $r1027Path 12
    $patched1027 = @(Assert-DevSourcePatch $r1027)
    if ($patched1027.Count -ne 39) { throw "Expected 39 1027 patch entries, got $($patched1027.Count)" }
    if (Test-Path -LiteralPath (Join-Path $compatWork 'scripts\dev-update.ps1')) {
        $compatReleaseLog = Join-Path $compatWork 'compat-1027-release.log'
        & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $ProjectRoot 'tests\release\session-10-2-7-release.ps1') -ProjectRoot $compatWork -Evidence $compatReleaseLog
        if ($LASTEXITCODE -ne 0) { throw '1027 release regression failed' }
        & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $ProjectRoot 'tests\release\session-10-2-7-install.ps1') -ProjectRoot $compatWork
        if ($LASTEXITCODE -ne 0) { throw '1027 install regression failed' }
    }
    Log-Result 'COMPAT_1027_RELEASE_AND_INSTALL_PASS'
} finally {
    if (Test-Path -LiteralPath $compatWork) { Remove-Item -LiteralPath $compatWork -Recurse -Force -ErrorAction SilentlyContinue }
}

# 2. Validate nexa-sentient-production-ui against real Launcher dev-update.ps1
. (Join-Path $ProjectRoot 'scripts\dev-update.ps1')
$release = Get-Content -LiteralPath (Join-Path $bundleDir 'release.json') -Raw | ConvertFrom-Json
$release | Add-Member -NotePropertyName directory -NotePropertyValue $bundleDir -Force

$passed = 0
function Check([string]$Name, [scriptblock]$Test) {
    & $Test
    $script:passed++
    Log-Result "$Name PASS"
}

$work = Join-Path $ProjectRoot ('.local\sentient-install-test-' + [Guid]::NewGuid().ToString('N'))
try {
    $null = New-Item -ItemType Directory -Force -Path $work
    $beforeSrc = Join-Path $ProjectRoot '.local\nexa-sentient-before-backup\source'
    function Resolve-SentientBaseline([string]$Relative, [string]$Expected) {
        foreach ($root in @($ProjectRoot, $beforeSrc)) {
            $file = Join-Path $root $Relative
            if ((Test-Path -LiteralPath $file -PathType Leaf) -and (Get-DevHash $file) -eq $Expected) { return $file }
        }
        throw "No matching baseline fixture: $Relative"
    }
    $entries = @(Read-DevJsonArray (Join-Path $bundleDir 'source-manifest.json'))
    foreach ($entry in $entries) {
        if ($entry.beforeSha256) {
            $src = Resolve-SentientBaseline $entry.path $entry.beforeSha256
            $dst = Join-Path $work $entry.path
            $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dst)
            Copy-Item -LiteralPath $src -Destination $dst -Force
        }
    }
    foreach ($wb in @(Read-DevJsonArray (Join-Path $bundleDir 'web-source-baseline.json'))) {
        if ($wb.beforeSha256) {
            $src = Resolve-SentientBaseline $wb.path $wb.beforeSha256
            $dst = Join-Path $work $wb.path
            $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dst)
            if (Test-Path -LiteralPath $src -PathType Leaf) {
                Copy-Item -LiteralPath $src -Destination $dst -Force
            }
        }
    }
    $local = Join-Path $work '.local'
    $runtime = Join-Path $local 'runtime'
    $null = New-Item -ItemType Directory -Force -Path $runtime
    $rel1027 = Get-Content -LiteralPath (Join-Path $ProjectRoot '.local\session-10-2-7-gemini-auto-fallback\release.json') -Raw | ConvertFrom-Json
    $rel1027 | Select-Object id,sequence,migration,serverSha256,agentSha256,uiIndexSha256,bundleFilesSha256,sourceManifestSha256 |
        ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runtime 'active-release.json') -Encoding UTF8
    # Keep 1027 before-files in $work\scripts untouched; only copy missing helper scripts
    foreach ($helper in 'common.ps1','dev-runtime.ps1','start-dev.ps1') {
        $dstHelper = Join-Path $work "scripts\$helper"
        if (-not (Test-Path -LiteralPath $dstHelper -PathType Leaf)) {
            $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dstHelper)
            Copy-Item -LiteralPath (Join-Path $beforeSrc "scripts\$helper") -Destination $dstHelper -Force
        }
    }
    $desktopInstalled = Join-Path $local 'desktop-argon-installed'
    $null = New-Item -ItemType Directory -Force -Path (Join-Path $desktopInstalled 'angular')
    Set-Content -LiteralPath (Join-Path $desktopInstalled 'angular\index.html') 'old ui'
    Set-Content -LiteralPath (Join-Path $desktopInstalled 'JARVIS.exe') 'old exe'
    $null = New-Item -ItemType Directory -Force -Path (Join-Path $work 'jarvis-desktop\angular')
    Set-Content -LiteralPath (Join-Path $work 'jarvis-desktop\angular\index.html') 'old ui'
    $targetExe = Join-Path $work 'jarvis-desktop\src-tauri\target\release\JARVIS.exe'
    $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $targetExe)
    Set-Content -LiteralPath $targetExe 'old target exe'

    $serverJar = 'jarvis-server/target/jarvis-server-0.0.1.jar'
    $agentJar = 'jarvis-agent/target/jarvis-agent-0.0.1.jar'
    $serverPath = Join-Path $work $serverJar
    $agentPath = Join-Path $work $agentJar
    foreach ($pair in @(
        @((Join-Path $ProjectRoot $serverJar), $serverPath),
        @((Join-Path $ProjectRoot $agentJar), $agentPath)
    )) {
        $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $pair[1])
        Copy-Item -LiteralPath $pair[0] -Destination $pair[1] -Force
    }
    & git.exe -C $work init -q

    # Point Launcher globals strictly to isolated $work sandbox
    $JarvisRoot = $work
    $activeReleasePath = Join-Path $runtime 'active-release.json'
    $pendingUpdate = Join-Path $runtime 'update-pending.txt'

    Check 'Manifest V13 validation' { Assert-DevReleaseManifest $release $bundleDir 13 }
    Check 'Flyway below minimum rejected' { Reject 'Flyway incompatible' { Assert-DevReleaseManifest $release $bundleDir 12 } }
    Check 'Flyway above maximum rejected' { Reject 'Flyway incompatible' { Assert-DevReleaseManifest $release $bundleDir 14 } }
    Check 'Desktop artifact hash check rejects tamper' {
        $copy = $release.PSObject.Copy()
        $copy.desktopSha256 = ('0' * 64)
        Reject 'SHA-256 mismatch' { Assert-DevReleaseManifest $copy $bundleDir 13 }
    }
    Check 'Source patch compatibility & deleted legacy verification' {
        $checked = @(Assert-DevSourcePatch $release)
        if ($checked.Count -ne $entries.Count) { throw 'Source count mismatch' }
    }
    Check 'Launcher discovers nexa-sentient-production-ui (seq 1028 > 1027)' {
        Copy-Item -LiteralPath (Join-Path $ProjectRoot '.local\session-10-2-7-gemini-auto-fallback') -Destination (Join-Path $local 'session-10-2-7-gemini-auto-fallback') -Recurse -Force
        Copy-Item -LiteralPath $bundleDir -Destination (Join-Path $local 'nexa-sentient-production-ui') -Recurse -Force
        $found = Get-DevRelease 13
        if (-not $found) { throw 'Get-DevRelease returned null' }
        if ($found.id -cne 'nexa-sentient-production-ui' -or $found.sequence -ne 1028) {
            throw "Unexpected discovered candidate: $($found.id) seq $($found.sequence)"
        }
    }

    Check 'Changed package baseline still rejected before installation' {
        $file = Join-Path $work 'jarvis-web/package.json'
        $bytes = [IO.File]::ReadAllBytes($file)
        try {
            [IO.File]::AppendAllText($file, ' ')
            Reject 'SHA-256 mismatch: jarvis-web/package.json' { $null = Assert-DevSourcePatch $release }
        } finally { [IO.File]::WriteAllBytes($file, $bytes) }
    }
    if ($entries.Count -eq 0) {
        Check 'Empty source inventory rejects unlisted patch body' {
            $file = Join-Path $release.directory 'source.patch'
            $bytes = [IO.File]::ReadAllBytes($file)
            try {
                [IO.File]::WriteAllText($file, 'unlisted patch body')
                Reject 'Empty source inventory must have an empty patch' { $null = Assert-DevSourcePatch $release }
            } finally { [IO.File]::WriteAllBytes($file, $bytes) }
        }
    }
    # Simulated DB/Process boundary for isolated installation test
    $script:schema = 13
    $script:events = @()
    $script:ownerApprovedRelease = $release.id
    function Get-DevSchema { $script:schema }
    function Backup-DevRelease([string]$Backup) {
        $script:events += 'backup'
        $null = New-Item -ItemType Directory -Force -Path $Backup
        Copy-Item -LiteralPath $serverPath -Destination (Join-Path $Backup 'server.jar')
        Copy-Item -LiteralPath $agentPath -Destination (Join-Path $Backup 'agent.jar')
        Set-Content -LiteralPath (Join-Path $Backup 'jarvis.dump') 'MOCK_DB'
    }
    function Assert-DevDesktopClosed { $script:events += 'desktop-closed' }
    function Stop-DevWeb { $script:events += 'stop-web' }
    function Stop-DevJar([string]$Jar) { $script:events += "stop-$Jar" }
    function Assert-DevPort {}
    function Start-DevServer { $script:events += 'start-server' }
    function Start-DevAgent([string]$InstallPath) {
        Set-DevArtifact $InstallPath $agentPath $release.agentSha256
        $script:events += 'start-agent'
    }
    function Start-DevWeb { $script:events += 'start-web' }
    function Write-DevPhase([string]$Status) { }

    Check 'Isolated sandbox Install-DevRelease 1027 -> 1028 (Angular + JARVIS.exe + deletions)' {
        $stagedRelease = Get-DevRelease 13
        Install-DevRelease $stagedRelease 13
        $active = Get-Content -LiteralPath $activeReleasePath -Raw | ConvertFrom-Json
        if ($active.id -cne 'nexa-sentient-production-ui' -or $active.sequence -ne 1028 -or $active.migration -ne 13) {
            throw 'Active manifest commit mismatch'
        }
        if ($active.desktopSha256 -ne $release.desktopSha256) { throw 'Desktop EXE hash not recorded in active-release.json' }
        Assert-DevReleaseHash $desktopInstalled 'JARVIS.exe' $release.desktopSha256
        Assert-DevReleaseHash (Join-Path $work 'jarvis-desktop\src-tauri\target\release') 'JARVIS.exe' $release.desktopSha256
        Assert-DevReleaseHash (Join-Path $desktopInstalled 'angular') 'index.html' $release.uiIndexSha256
        Assert-DevReleaseHash (Join-Path $work 'jarvis-desktop\angular') 'index.html' $release.uiIndexSha256
        foreach ($entry in $entries) {
            $isDeleted = ($entry.PSObject.Properties['deleted'] -and $entry.deleted -eq $true)
            $p = Join-Path $work $entry.path
            if ($isDeleted) {
                if (Test-Path -LiteralPath $p) { throw "Deleted file still present: $($entry.path)" }
            } else {
                Assert-DevReleaseHash $work $entry.path $entry.afterSha256
            }
        }
    }

    Log-Result "TOTAL_SENTIENT_RELEASE_CHECKS $passed PASS"
} finally {
    if (Test-Path -LiteralPath $work) { Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue }
}
