# Session 13A Baseline & Provenance Offline Fixture (A-T1)
# Isolated temporary sandbox verification: never modifies D:\jarvis\.local, source files, or databases.
$ErrorActionPreference = 'Stop'

$repoRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..')).Path
. (Join-Path $repoRoot 'scripts\common.ps1')
. (Join-Path $repoRoot 'scripts\dev-update.ps1')
. (Join-Path $repoRoot 'scripts\dev-release-bundle.ps1')

function Assert-True([bool]$Condition, [string]$Message) {
    if (-not $Condition) {
        throw "A-T1 ASSERTION FAILED: $Message"
    }
}

function Assert-Throws([scriptblock]$Action, [string]$ExpectedPattern, [string]$Label) {
    $threw = $false
    try {
        & $Action
    } catch {
        $threw = $true
        $msg = $_.Exception.Message
        Assert-True ($msg -match $ExpectedPattern) "$Label threw unexpected message '$msg' (expected regex '$ExpectedPattern')"
        Write-Output "PASS [$Label]: rejected with -> $msg"
    }
    Assert-True $threw "$Label succeeded when rejection was expected."
}

$sandbox = Join-Path $env:TEMP ("nexa-13a-fixture-" + [guid]::NewGuid().ToString('N').Substring(0, 8))
try {
    # 1. Verify active-release.json vs real 1038 registry entry (read-only)
    $JarvisRoot = $repoRoot
    $activePath = Join-Path $repoRoot '.local\runtime\active-release.json'
    Assert-True (Test-Path -LiteralPath $activePath -PathType Leaf) 'active-release.json must exist'
    $active = Get-Content -LiteralPath $activePath -Raw | ConvertFrom-Json
    Assert-True ($active.id -ceq 'nexa-session-12-stabilization-audit') "Expected active id nexa-session-12-stabilization-audit, got $($active.id)"
    Assert-True ([int]$active.sequence -eq 1038) "Expected active sequence 1038, got $($active.sequence)"
    Assert-True ([int]$active.migration -eq 14) "Expected active migration 14, got $($active.migration)"

    $candidateDir = Join-Path $repoRoot '.local\nexa-session-12-stabilization-audit'
    $candidate = Get-Content -LiteralPath (Join-Path $candidateDir 'release.json') -Raw | ConvertFrom-Json
    $candidate | Add-Member -NotePropertyName directory -NotePropertyValue $candidateDir -Force
    Assert-DevReleaseManifest -Release $candidate -Directory $candidateDir -Schema 14
    Assert-DevSourcePatch -Release $candidate
    Assert-True ($active.serverSha256 -eq $candidate.serverSha256) 'Active serverSha256 matches 1038'
    Assert-True ($active.agentSha256 -eq $candidate.agentSha256) 'Active agentSha256 matches 1038'
    Assert-True ($active.uiIndexSha256 -eq $candidate.uiIndexSha256) 'Active uiIndexSha256 matches 1038'
    Write-Output 'PASS [active-1038-readonly]: manifest & 71/71 web-source-baseline verified.'

    # 2. Verify V14 backup snapshot & migrations V1..V14 (read-only)
    $backup19 = Join-Path $repoRoot '.local\runtime\backup-20261119-082840-773'
    $dumpPath = Join-Path $backup19 'jarvis.dump'
    Assert-True (Test-Path -LiteralPath $dumpPath -PathType Leaf) 'backup-20261119-082840-773/jarvis.dump must exist'
    $fs = [IO.File]::OpenRead($dumpPath)
    try {
        $hdr = New-Object byte[] 5
        $read = $fs.Read($hdr, 0, 5)
        Assert-True ($read -eq 5 -and [Text.Encoding]::ASCII.GetString($hdr) -ceq 'PGDMP') 'jarvis.dump must have PGDMP header'
    } finally {
        $fs.Dispose()
    }
    $bComplete = Get-Content -LiteralPath (Join-Path $backup19 'backup-complete.json') -Raw | ConvertFrom-Json
    Assert-True ([int]$bComplete.schema -eq 14) "Expected V14 backup schema, got $($bComplete.schema)"
    $migFiles = @(Get-ChildItem -LiteralPath (Join-Path $repoRoot 'jarvis-server\src\main\resources\db\migration') -Filter 'V*.sql' -File)
    Assert-True ($migFiles.Count -eq 14) "Expected 14 Flyway migrations V1..V14, found $($migFiles.Count)"
    Write-Output "PASS [v14-backup-migrations]: PGDMP V14 dump ($($bComplete.verifiedBackupFiles) backup files) and V1..V14 SQL files verified."

    # 3. Verify dirty-source snapshot determinism & negative provenance gate on 1038
    $porcelain = @(git -c safe.directory=D:/jarvis -c core.quotepath=false status --porcelain=v1)
    Assert-True ($porcelain.Count -gt 0) 'Expected dirty working tree on baseline'
    $smEntries = @(Read-DevJsonArray (Join-Path $candidateDir 'source-manifest.json'))
    $spLen = (Get-Item -LiteralPath (Join-Path $candidateDir 'source.patch')).Length
    $provenanceGate = if ($smEntries.Count -eq 0 -and $spLen -eq 0) { 'PARTIAL_INCONCLUSIVE' } else { 'DECLARED' }
    Assert-True ($provenanceGate -ceq 'PARTIAL_INCONCLUSIVE') 'Empty 1038 source-manifest.json + empty source.patch must evaluate to PARTIAL_INCONCLUSIVE'
    Write-Output "PASS [provenance-gate]: porcelain=$($porcelain.Count), 1038 source-to-JAR gate=$provenanceGate"

    # 4. Isolated temp sandbox copy & tamper rejection tests (mutating ONLY $sandbox)
    $sbCandidateParent = Join-Path $sandbox 'candidate'
    $sbCandidate = Join-Path $sbCandidateParent 'nexa-session-12-stabilization-audit'
    $sbWeb = Join-Path $sandbox 'jarvis-web'
    New-Item -ItemType Directory -Force -Path $sbCandidateParent | Out-Null
    Copy-Item -LiteralPath $candidateDir -Destination $sbCandidateParent -Recurse -Force
    New-Item -ItemType Directory -Force -Path $sbWeb | Out-Null
    foreach ($webEntry in @('src', 'angular.json', 'package.json', 'package-lock.json', 'tsconfig.app.json', 'tsconfig.json')) {
        $srcItem = Join-Path $repoRoot ("jarvis-web\" + $webEntry)
        if (Test-Path -LiteralPath $srcItem -PathType Container) {
            Copy-Item -LiteralPath $srcItem -Destination $sbWeb -Recurse -Force
        } else {
            Copy-Item -LiteralPath $srcItem -Destination (Join-Path $sbWeb $webEntry) -Force
        }
    }

    $JarvisRoot = $sandbox
    $sbRelease = Get-Content -LiteralPath (Join-Path $sbCandidate 'release.json') -Raw | ConvertFrom-Json
    $sbRelease | Add-Member -NotePropertyName directory -NotePropertyValue $sbCandidate -Force
    Assert-DevReleaseManifest -Release $sbRelease -Directory $sbCandidate -Schema 14
    Assert-DevSourcePatch -Release $sbRelease
    Write-Output 'PASS [sandbox-baseline]: untouched sandbox copy passes manifest & source patch validation.'

    # 4a. Single Web CSS file tamper without manifest update
    $stylesPath = Join-Path $sandbox 'jarvis-web\src\styles.scss'
    $origStylesBytes = [IO.File]::ReadAllBytes($stylesPath)
    Set-Content -LiteralPath $stylesPath -Value ((Get-Content -LiteralPath $stylesPath -Raw) + "`n/* 13a-tamper */`n") -NoNewline -Encoding UTF8
    Assert-Throws { Assert-DevSourcePatch -Release $sbRelease } 'SHA-256 mismatch' 'tamper-web-css'
    [IO.File]::WriteAllBytes($stylesPath, $origStylesBytes)
    Assert-DevSourcePatch -Release $sbRelease

    # 4b. source.patch tamper without manifest hash update, AND non-empty patch with empty source-manifest
    $sbReleasePath = Join-Path $sbCandidate 'release.json'
    $origReleaseBytes = [IO.File]::ReadAllBytes($sbReleasePath)
    $patchPath = Join-Path $sbCandidate 'source.patch'
    $origPatchBytes = [IO.File]::ReadAllBytes($patchPath)
    Set-Content -LiteralPath $patchPath -Value "# synthetic tamper diff`n" -NoNewline -Encoding UTF8
    Assert-Throws { Assert-DevReleaseManifest -Release $sbRelease -Directory $sbCandidate -Schema 14 } 'SHA-256 mismatch' 'tamper-source-patch-sha'
    $sbRelease.sourcePatchSha256 = (Get-DevHash $patchPath)
    Set-Content -LiteralPath $sbReleasePath -Value ($sbRelease | ConvertTo-Json -Depth 10) -Encoding UTF8
    Assert-Throws { Assert-DevSourcePatch -Release $sbRelease } 'Empty source inventory must have an empty patch\.' 'tamper-empty-manifest-nonempty-patch'
    # Restore source.patch and release.json before runtime asset tamper check
    [IO.File]::WriteAllBytes($patchPath, $origPatchBytes)
    [IO.File]::WriteAllBytes($sbReleasePath, $origReleaseBytes)
    $sbRelease = Get-Content -LiteralPath $sbReleasePath -Raw | ConvertFrom-Json
    $sbRelease | Add-Member -NotePropertyName directory -NotePropertyValue $sbCandidate -Force
    Assert-DevReleaseManifest -Release $sbRelease -Directory $sbCandidate -Schema 14

    # 4c. Sandbox angular/index.html runtime asset tamper
    $sbIdx = Join-Path $sbCandidate 'angular\index.html'
    $origIdxBytes = [IO.File]::ReadAllBytes($sbIdx)
    Set-Content -LiteralPath $sbIdx -Value ((Get-Content -LiteralPath $sbIdx -Raw) + "<!-- tamper -->") -NoNewline -Encoding UTF8
    Assert-Throws { Assert-DevReleaseManifest -Release $sbRelease -Directory $sbCandidate -Schema 14 } 'SHA-256 mismatch: angular/index\.html' 'tamper-runtime-index'
    [IO.File]::WriteAllBytes($sbIdx, $origIdxBytes)

    Write-Output 'ALL SESSION 13A A-T1 FIXTURE CHECKS PASSED'
} finally {
    if (Test-Path -LiteralPath $sandbox) {
        Remove-Item -LiteralPath $sandbox -Recurse -Force -ErrorAction SilentlyContinue
    }
}
