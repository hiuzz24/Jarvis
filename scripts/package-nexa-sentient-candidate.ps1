param(
    [string]$ProjectRoot = (Split-Path -Parent $PSScriptRoot),
    [string]$BeforeSourceRoot = $ProjectRoot,
    [string]$CandidateDir = (Join-Path (Split-Path -Parent $PSScriptRoot) '.local\nexa-sentient-production-ui')
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
. (Join-Path $ProjectRoot 'scripts\dev-update.ps1')

$ProjectRoot = (Resolve-Path -LiteralPath $ProjectRoot).Path.TrimEnd('\')
$BeforeSourceRoot = (Resolve-Path -LiteralPath $BeforeSourceRoot).Path.TrimEnd('\')
$CandidateDir = [IO.Path]::GetFullPath($CandidateDir)

# Never delete an existing candidate while generating its replacement.
$allowedRoot = [IO.Path]::GetFullPath((Join-Path $ProjectRoot '.local')).TrimEnd('\') + '\'
if (-not $CandidateDir.StartsWith($allowedRoot, [StringComparison]::OrdinalIgnoreCase)) { throw 'Candidate output must stay inside the project .local directory.' }
if ((Split-Path $CandidateDir -Leaf) -cne 'nexa-sentient-production-ui') { throw 'Candidate directory must match the release id.' }
if (Test-Path -LiteralPath $CandidateDir) { throw 'Candidate output already exists. Use a new staging parent; existing releases are never overwritten.' }
$null = New-Item -ItemType Directory -Force -Path $CandidateDir
# 1. Copy runtime binaries & built Angular assets
$serverSrc = Join-Path $ProjectRoot 'jarvis-server\target\jarvis-server-0.0.1.jar'
$agentSrc = Join-Path $ProjectRoot 'jarvis-agent\target\jarvis-agent-0.0.1.jar'
$angularSrc = Join-Path $ProjectRoot 'jarvis-desktop\angular'
$exeSrc = Join-Path $ProjectRoot 'jarvis-desktop\src-tauri\target\release\JARVIS.exe'

Copy-Item -LiteralPath $serverSrc -Destination (Join-Path $CandidateDir 'jarvis-server-0.0.1.jar') -Force
Copy-Item -LiteralPath $agentSrc -Destination (Join-Path $CandidateDir 'jarvis-agent-0.0.1.jar') -Force
Copy-Item -LiteralPath $angularSrc -Destination (Join-Path $CandidateDir 'angular') -Recurse -Force
$desktopOut = Join-Path $CandidateDir 'desktop'
$null = New-Item -ItemType Directory -Force -Path $desktopOut
Copy-Item -LiteralPath $exeSrc -Destination (Join-Path $desktopOut 'JARVIS.exe') -Force

# 2. Collect exact before -> after file set for source-manifest & source.patch
function Get-TrackedRelativeFiles([string]$Root) {
    $set = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::Ordinal)
    if (-not (Test-Path -LiteralPath $Root)) { return ,$set }
    # Web sources
    $webRoot = Join-Path $Root 'jarvis-web'
    if (Test-Path -LiteralPath (Join-Path $webRoot 'src')) {
        foreach ($f in Get-ChildItem -LiteralPath (Join-Path $webRoot 'src') -File -Recurse) {
            $rel = $f.FullName.Substring($Root.Length + 1).Replace('\','/')
            $null = $set.Add($rel)
        }
    }
    foreach ($cfg in 'angular.json','package.json','package-lock.json','tsconfig.json','tsconfig.app.json','THIRD_PARTY_LICENSES.md') {
        if (Test-Path -LiteralPath (Join-Path $webRoot $cfg) -PathType Leaf) {
            $null = $set.Add("jarvis-web/$cfg")
        }
    }
    # Desktop sources
    $deskRoot = Join-Path $Root 'jarvis-desktop'
    if (Test-Path -LiteralPath (Join-Path $deskRoot 'build.ps1') -PathType Leaf) {
        $null = $set.Add('jarvis-desktop/build.ps1')
    }
    if (Test-Path -LiteralPath (Join-Path $deskRoot 'src-tauri\src')) {
        foreach ($f in Get-ChildItem -LiteralPath (Join-Path $deskRoot 'src-tauri\src') -File -Recurse) {
            $null = $set.Add($f.FullName.Substring($Root.Length + 1).Replace('\','/'))
        }
    }
    # Launcher scripts
    if (Test-Path -LiteralPath (Join-Path $Root 'scripts')) {
        foreach ($f in Get-ChildItem -LiteralPath (Join-Path $Root 'scripts') -File -Filter '*.ps1') {
            $null = $set.Add($f.FullName.Substring($Root.Length + 1).Replace('\','/'))
        }
    }
    ,$set
}

$beforeFiles = Get-TrackedRelativeFiles $BeforeSourceRoot
$afterFiles = Get-TrackedRelativeFiles $ProjectRoot
# Include new sentient docs and verification/release scripts explicitly
foreach ($extra in @(
    'docs/design/sentient-implementation-audit.md',
    'docs/design/sentient-component-mapping.md',
    'docs/design/sentient-visual-acceptance.md',
    'docs/design/sentient-reference/code.html',
    'docs/design/sentient-reference/DESIGN.md',
    'docs/design/sentient-reference/screen.png',
    'docs/sessions/nexa-sentient-production-ui.md',
    'tests/e2e/nexa-sentient-verification.cjs',
    'tests/release/nexa-sentient-release.ps1'
)) {
    if (Test-Path -LiteralPath (Join-Path $ProjectRoot $extra) -PathType Leaf) {
        $null = $afterFiles.Add($extra)
        if (Test-Path -LiteralPath (Join-Path $BeforeSourceRoot $extra) -PathType Leaf) { $null = $beforeFiles.Add($extra) }
    }
}

$allPaths = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::Ordinal)
foreach ($p in $beforeFiles) { $null = $allPaths.Add($p) }
foreach ($p in $afterFiles) { $null = $allPaths.Add($p) }

$tmpGit = Join-Path $ProjectRoot ('.local\stage-git-' + [Guid]::NewGuid().ToString('N'))
$manifestEntries = @()
try {
    $null = New-Item -ItemType Directory -Force -Path $tmpGit
    & git.exe -C $tmpGit init -q
    & git.exe -C $tmpGit config core.autocrlf false
    & git.exe -C $tmpGit config core.quotepath false
    & git.exe -C $tmpGit config user.name 'NEXA Release Packager'
    & git.exe -C $tmpGit config user.email 'release@nexa.local'

    $changed = @()
    foreach ($rel in ($allPaths | Sort-Object)) {
        $inBefore = $beforeFiles.Contains($rel)
        $inAfter = $afterFiles.Contains($rel)
        $bPath = Join-Path $BeforeSourceRoot $rel
        $aPath = Join-Path $ProjectRoot $rel
        $bHash = if ($inBefore -and (Test-Path -LiteralPath $bPath -PathType Leaf)) { Get-DevHash $bPath } else { $null }
        $aHash = if ($inAfter -and (Test-Path -LiteralPath $aPath -PathType Leaf)) { Get-DevHash $aPath } else { $null }
        if ($bHash -ceq $aHash) { continue }
        $changed += [pscustomobject]@{
            path = $rel
            bPath = $bPath
            aPath = $aPath
            beforeSha256 = $bHash
            afterSha256 = $aHash
            deleted = ($inBefore -and -not $inAfter)
        }
    }

    # Commit 1: Before 1027 files for modified + deleted items
    foreach ($item in $changed) {
        if ($item.beforeSha256) {
            $dst = Join-Path $tmpGit $item.path
            $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dst)
            [IO.File]::WriteAllBytes($dst, [IO.File]::ReadAllBytes($item.bPath))
        }
    }
    & git.exe -C $tmpGit add -A
    & git.exe -C $tmpGit commit -q --allow-empty -m 'baseline-1027'

    # Commit 2: After SENTIENT files + Stage bundle source/ directory
    $bundleSourceRoot = Join-Path $CandidateDir 'source'
    $null = New-Item -ItemType Directory -Force -Path $bundleSourceRoot
    foreach ($item in $changed) {
        $gitFile = Join-Path $tmpGit $item.path
        if ($item.deleted) {
            if (Test-Path -LiteralPath $gitFile) { Remove-Item -LiteralPath $gitFile -Force }
            $manifestEntries += [pscustomobject]@{
                path = $item.path
                beforeSha256 = $item.beforeSha256
                afterSha256 = $null
                deleted = $true
            }
        } else {
            $bytes = [IO.File]::ReadAllBytes($item.aPath)
            $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $gitFile)
            [IO.File]::WriteAllBytes($gitFile, $bytes)
            $bundleFile = Join-Path $bundleSourceRoot $item.path
            $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $bundleFile)
            [IO.File]::WriteAllBytes($bundleFile, $bytes)
            $manifestEntries += [pscustomobject]@{
                path = $item.path
                beforeSha256 = $item.beforeSha256
                afterSha256 = $item.afterSha256
            }
        }
    }
    & git.exe -C $tmpGit add -A
    & git.exe -C $tmpGit commit -q --allow-empty -m 'nexa-sentient-production-ui'

    # Export canonical unified binary patch with --no-renames so every manifest entry gets a diff --git a/... b/... header
    $patchPath = Join-Path $CandidateDir 'source.patch'
    $psi = [Diagnostics.ProcessStartInfo]::new('git.exe', "-c core.quotepath=false -C `"$tmpGit`" diff --binary --no-renames HEAD~1 HEAD")
    $psi.RedirectStandardOutput = $true
    $psi.UseShellExecute = $false
    $p = [Diagnostics.Process]::Start($psi)
    $ms = [IO.MemoryStream]::new()
    $p.StandardOutput.BaseStream.CopyTo($ms)
    $p.WaitForExit()
    if ($p.ExitCode -ne 0) { throw 'git diff failed' }
    [IO.File]::WriteAllBytes($patchPath, $ms.ToArray())
} finally {
    if (Test-Path -LiteralPath $tmpGit) { Remove-Item -LiteralPath $tmpGit -Recurse -Force -ErrorAction SilentlyContinue }
}

$sourceManifestPath = Join-Path $CandidateDir 'source-manifest.json'
ConvertTo-Json -InputObject @($manifestEntries) -Depth 5 | Set-Content -LiteralPath $sourceManifestPath -Encoding UTF8

# 3. Create provisional release.json (required by seal-dev-release.ps1) then seal!
$provisional = [ordered]@{
    format = 2
    id = 'nexa-sentient-production-ui'
    sequence = 1028
    minimumMigration = 13
    migration = 13
    protocol = 'browser_modes_v10'
    acceptance = 'NEXA SENTIENT Production UI (Angular 21 + Tauri 2 Ambient Window + 3 Themes + 10 Ambient States + Zero CDN)'
    requiresOwnerReview = $true
    automaticDeploymentAllowed = $false
    desktopAssets = 'angular+desktop'
    desktopExeUnchanged = $false
    serverArtifact = 'jarvis-server-0.0.1.jar'
    serverSha256 = (Get-DevHash (Join-Path $CandidateDir 'jarvis-server-0.0.1.jar'))
    agentArtifact = 'jarvis-agent-0.0.1.jar'
    agentSha256 = (Get-DevHash (Join-Path $CandidateDir 'jarvis-agent-0.0.1.jar'))
    desktopArtifact = 'desktop/JARVIS.exe'
    desktopSha256 = (Get-DevHash (Join-Path $CandidateDir 'desktop\JARVIS.exe'))
    uiIndexSha256 = (Get-DevHash (Join-Path $CandidateDir 'angular\index.html'))
    sourcePatchSha256 = (Get-DevHash (Join-Path $CandidateDir 'source.patch'))
    sourceManifestSha256 = (Get-DevHash $sourceManifestPath)
}
$provisional | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $CandidateDir 'release.json') -Encoding UTF8

& powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $ProjectRoot 'scripts\seal-dev-release.ps1') `
    -Directory $CandidateDir `
    -TrustedAngularBuild $angularSrc `
    -TrustedWebSource (Join-Path $ProjectRoot 'jarvis-web') `
    -SourceRoot $BeforeSourceRoot
if ($LASTEXITCODE -ne 0) { throw 'seal-dev-release.ps1 failed.' }
$ready = Get-Content -LiteralPath (Join-Path $CandidateDir 'release.json') -Raw | ConvertFrom-Json
$ready | Add-Member -NotePropertyName directory -NotePropertyValue $CandidateDir
$previousRoot = $JarvisRoot
try {
    $JarvisRoot = $BeforeSourceRoot
    $null = Assert-DevSourcePatch $ready
} finally { $JarvisRoot = $previousRoot }
Write-Host "Packaged & sealed candidate cleanly: $CandidateDir ($($manifestEntries.Count) source changes)"
