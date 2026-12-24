param(
    [Parameter(Mandatory=$true)][string]$Directory,
    [Parameter(Mandatory=$true)][string]$TrustedAngularBuild,
    [Parameter(Mandatory=$true)][string]$TrustedWebSource,
    [string]$TrustedExtensionBuild,
    [string]$SourceRoot = (Split-Path -Parent $PSScriptRoot)
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'dev-update.ps1')
$Directory = (Resolve-Path -LiteralPath $Directory).Path.TrimEnd('\')
$TrustedAngularBuild = (Resolve-Path -LiteralPath $TrustedAngularBuild).Path
$release = Get-Content -LiteralPath (Join-Path $Directory 'release.json') -Raw | ConvertFrom-Json
# Verify the original producer's commitments BEFORE generating a richer inventory.
$verifyPairs = @(
    @($release.serverArtifact,$release.serverSha256), @($release.agentArtifact,$release.agentSha256),
    @('angular/index.html',$release.uiIndexSha256), @('source.patch',$release.sourcePatchSha256),
    @('source-manifest.json',$release.sourceManifestSha256)
)
if ($release.desktopExeUnchanged -eq $false -and $release.desktopArtifact) {
    $verifyPairs += ,@($release.desktopArtifact,$release.desktopSha256)
}
foreach ($pair in $verifyPairs) { Assert-DevReleaseHash $Directory $pair[0] $pair[1] }
$changes = @{}
foreach ($entry in @(Read-DevJsonArray (Join-Path $Directory 'source-manifest.json'))) { $changes[$entry.path] = $entry }
$trustedFiles = @(Get-ChildItem -LiteralPath (Join-Path $TrustedWebSource 'src') -File -Recurse | ForEach-Object { $_.FullName.Substring($TrustedWebSource.TrimEnd('\').Length + 1).Replace('\','/') })
$trustedFiles += @('angular.json','package.json','package-lock.json','tsconfig.json','tsconfig.app.json')
$baseline = @($trustedFiles | Sort-Object -Unique | ForEach-Object {
    $relative = "jarvis-web/$_"
    $source = Get-DevBundlePath $SourceRoot $relative
    $proposed = if ($changes.ContainsKey($relative)) { Get-DevBundlePath $Directory "source/$relative" } else { $source }
    $expected = Get-DevHash (Get-DevBundlePath $TrustedWebSource $_)
    if ((Get-DevHash $proposed) -ne $expected) { throw "Web build/source mismatch: $relative. Rebuild, do not reseal stale assets." }
    [pscustomobject]@{path=$relative;beforeSha256=$(if (Test-Path -LiteralPath $source) { Get-DevHash $source } else { $null });afterSha256=$expected}
})
foreach ($entry in $changes.Values) {
    $isDeleted = ($entry.PSObject.Properties['deleted'] -and $entry.deleted -eq $true)
    if ($isDeleted -and $entry.path -like 'jarvis-web/*') {
        $source = Get-DevBundlePath $SourceRoot $entry.path
        $beforeHash = if (Test-Path -LiteralPath $source) { Get-DevHash $source } else { $entry.beforeSha256 }
        $baseline += [pscustomobject]@{path=$entry.path;beforeSha256=$beforeHash;afterSha256=$null}
    }
}
ConvertTo-Json -InputObject @($baseline) -Depth 4 | Set-Content -LiteralPath (Join-Path $Directory 'web-source-baseline.json') -Encoding UTF8
$release | Add-Member -NotePropertyName webSourceBaselineSha256 -NotePropertyValue (Get-DevHash (Join-Path $Directory 'web-source-baseline.json')) -Force
$files = @($release.serverArtifact,$release.agentArtifact,'source.patch','source-manifest.json','web-source-baseline.json')
$folders = @('angular','source')
if (Test-Path -LiteralPath (Join-Path $Directory 'extension')) {
    if (-not $TrustedExtensionBuild) { throw 'Extension artifact requires its trusted source snapshot.' }
    $TrustedExtensionBuild = (Resolve-Path -LiteralPath $TrustedExtensionBuild).Path
    $folders += 'extension'
}
if ($release.desktopExeUnchanged -eq $false -and $release.desktopArtifact) {
    $folders += 'desktop'
}
foreach ($folder in $folders) {
    if (-not (Test-Path -LiteralPath (Join-Path $Directory $folder) -PathType Container)) { continue }
    foreach ($file in Get-ChildItem -LiteralPath (Join-Path $Directory $folder) -File -Recurse) {
        $relative = $file.FullName.Substring($Directory.Length + 1).Replace('\','/')
        $null = Get-DevBundlePath $Directory $relative
        if ($folder -eq 'extension') { Assert-DevReleaseHash $TrustedExtensionBuild $relative.Substring(10) (Get-DevHash $file.FullName) }
        if ($folder -eq 'angular' -and $file.Name -ne 'build-meta.json') {
            Assert-DevReleaseHash $TrustedAngularBuild $relative.Substring(8) (Get-DevHash $file.FullName)
        }
        $files += $relative
    }
}
foreach ($entry in @(Read-DevJsonArray (Join-Path $Directory 'source-manifest.json'))) {
    $isDeleted = ($entry.PSObject.Properties['deleted'] -and $entry.deleted -eq $true)
    if (-not $isDeleted) { Assert-DevReleaseHash $Directory "source/$($entry.path)" $entry.afterSha256 }
}
$inventory = @($files | Sort-Object -Unique | ForEach-Object { [pscustomobject]@{ path=$_; sha256=(Get-DevHash (Join-Path $Directory $_)) } })
$inventory | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $Directory 'bundle-files.json') -Encoding UTF8
$release.format = 2
$release | Add-Member -NotePropertyName bundleFilesSha256 -NotePropertyValue (Get-DevHash (Join-Path $Directory 'bundle-files.json')) -Force
Assert-DevReleaseManifest $release $Directory $release.minimumMigration
$release | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $Directory 'release.json') -Encoding UTF8
$release.PSObject.Properties | Where-Object { $_.Name.EndsWith('Sha256') } | ForEach-Object { "$($_.Name) $($_.Value)" } |
    Set-Content -LiteralPath (Join-Path $Directory 'SHA256.txt') -Encoding UTF8
Write-Host "Sealed format 2 bundle: $($release.id); $($inventory.Count) verified files. Not installed."
