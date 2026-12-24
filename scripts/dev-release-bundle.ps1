# Data-only release bundles. Paths and hashes are checked before any service is stopped.
function Read-DevJsonArray([string]$Path) {
    # ConvertFrom-Json emits arrays differently in Windows PowerShell 5.1 and 7.
    $decoded = Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json
    foreach ($item in $decoded) { $item }
}

function Get-DevBundlePath([string]$Base, [string]$Relative) {
    if ([string]::IsNullOrWhiteSpace($Relative) -or $Relative -cnotmatch '^[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)*$' -or
        @($Relative.Split('/') | Where-Object { $_ -in @('.','..','.git','.env','node_modules') }).Count) {
        throw "Unsafe bundle path: $Relative"
    }
    $path = [IO.Path]::GetFullPath((Join-Path $Base $Relative))
    $current = $Base
    foreach ($part in $Relative.Split('/')) {
        $current = Join-Path $current $part
        if ((Test-Path -LiteralPath $current) -and ((Get-Item -LiteralPath $current -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw "Reparse point in bundle path: $Relative"
        }
    }
    $path
}

function Assert-DevReleaseHash([string]$Base, [string]$Relative, [string]$Expected) {
    if ($Expected -notmatch '^[A-Fa-f0-9]{64}$') { throw "Missing/invalid SHA-256: $Relative" }
    $path = Get-DevBundlePath $Base $Relative
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing release file: $Relative" }
    if ((Get-DevHash $path) -ne $Expected) { throw "SHA-256 mismatch: $Relative" }
}

function Assert-DevReleaseManifest($Release, [string]$Directory, [int]$Schema) {
    if ($Release.format -notin @(1,2)) { throw "Unsupported manifest format: $($Release.format); supported: 1, 2." }
    if ($Release.id -cne (Split-Path $Directory -Leaf) -or $Release.id -cnotmatch '^(?:session-\d{2}(?:-\d+)+(?:-[a-z][a-z0-9]*(?:-[a-z0-9]+)*)?|nexa-[a-z][a-z0-9]*(?:-[a-z0-9]+)*)$') {
        throw 'Release id must match its directory and the session/nexa release naming convention.'
    }
    foreach ($field in 'sequence','minimumMigration','migration') {
        if (($Release.$field -isnot [int] -and $Release.$field -isnot [long]) -or $Release.$field -lt 1) { throw "Invalid integer: $field" }
    }
    if ($Release.minimumMigration -gt $Release.migration -or $Schema -lt $Release.minimumMigration -or $Schema -gt $Release.migration) {
        throw "Flyway incompatible: database V$Schema, supported V$($Release.minimumMigration)..V$($Release.migration)."
    }
    if ($Release.protocol -cne 'browser_modes_v10') { throw "Unsupported Agent protocol: $($Release.protocol)" }
    foreach ($role in 'server','agent') {
        $name = $Release."${role}Artifact"
        if ($name -cne "jarvis-$role-0.0.1.jar") { throw "Unexpected $role artifact: $name" }
        Assert-DevReleaseHash $Directory $name $Release."${role}Sha256"
    }
    if ($Release.format -eq 1) {
        if ($Release.sourcePatchSha256 -or $Release.uiIndexSha256) { throw 'Extended source/UI bundle requires manifest format 2 and a complete bundle file inventory.' }
        return
    }
    $updatesDesktopExe = $Release.desktopAssets -ceq 'angular+desktop' -and $Release.desktopExeUnchanged -eq $false
    if ((($Release.desktopAssets -cne 'angular' -or $Release.desktopExeUnchanged -ne $true) -and -not $updatesDesktopExe) -or
        $Release.requiresOwnerReview -ne $true -or $Release.automaticDeploymentAllowed -ne $false) {
        throw 'Extended bundle must retain Owner review and a valid Desktop asset policy.'
    }
    if ($updatesDesktopExe) {
        if ($Release.desktopArtifact -cne 'desktop/JARVIS.exe') { throw "Unexpected desktop artifact: $($Release.desktopArtifact)" }
        Assert-DevReleaseHash $Directory $Release.desktopArtifact $Release.desktopSha256
    }
    Assert-DevReleaseHash $Directory 'bundle-files.json' $Release.bundleFilesSha256
    $files = @(Read-DevJsonArray (Join-Path $Directory 'bundle-files.json'))
    $seen = @{}
    foreach ($file in $files) {
        if ($seen.ContainsKey($file.path)) { throw "Duplicate bundle file: $($file.path)" }
        $seen[$file.path] = $true
        Assert-DevReleaseHash $Directory $file.path $file.sha256
    }
    $requiredManifest = @($Release.serverArtifact,$Release.agentArtifact,'angular/index.html','angular/build-meta.json','source.patch','source-manifest.json','web-source-baseline.json')
    if ($updatesDesktopExe) { $requiredManifest += $Release.desktopArtifact }
    foreach ($required in $requiredManifest) {
        if (-not $seen.ContainsKey($required)) { throw "Bundle inventory missing: $required" }
    }
    Assert-DevReleaseHash $Directory 'angular/index.html' $Release.uiIndexSha256
    Assert-DevReleaseHash $Directory 'source.patch' $Release.sourcePatchSha256
    Assert-DevReleaseHash $Directory 'source-manifest.json' $Release.sourceManifestSha256
    Assert-DevReleaseHash $Directory 'web-source-baseline.json' $Release.webSourceBaselineSha256
    $inventoryFolders = @('angular','source')
    if (Test-Path -LiteralPath (Join-Path $Directory 'extension')) { $inventoryFolders += 'extension' }
    if ($updatesDesktopExe -or (Test-Path -LiteralPath (Join-Path $Directory 'desktop'))) { $inventoryFolders += 'desktop' }
    foreach ($folder in $inventoryFolders) {
        foreach ($item in Get-ChildItem -LiteralPath (Join-Path $Directory $folder) -Recurse -Force) {
            $relative = $item.FullName.Substring($Directory.Length + 1).Replace('\','/')
            $null = Get-DevBundlePath $Directory $relative
            if (-not $item.PSIsContainer -and -not $seen.ContainsKey($relative)) { throw "Uninventoried bundle file: $relative" }
        }
    }
    $meta = Get-Content -LiteralPath (Join-Path $Directory 'angular/build-meta.json') -Raw | ConvertFrom-Json
    if ($meta.buildId -cne $Release.id -or $meta.indexSha256 -ne $Release.uiIndexSha256) { throw 'Angular build identity does not match release.' }
    foreach ($asset in @($meta.mainJs,$meta.stylesCss)) {
        if (-not $asset -or -not $seen.ContainsKey("angular/$asset")) { throw "Missing Angular entry asset: $asset" }
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $jar = [IO.Compression.ZipFile]::OpenRead((Join-Path $Directory $Release.serverArtifact))
    try {
        for ($version = $Schema + 1; $version -le $Release.migration; $version++) {
            if (@($jar.Entries | Where-Object { $_.FullName -match "^BOOT-INF/classes/db/migration/V${version}__.+\.sql$" }).Count -ne 1) {
                throw "Server artifact must contain exactly one Flyway V$version migration."
            }
        }
    } finally { $jar.Dispose() }
}

function Assert-DevSourcePatch($Release) {
    $baseline = @(Read-DevJsonArray (Join-Path $Release.directory 'web-source-baseline.json'))
    $known = @{}
    foreach ($file in $baseline) {
        $known[$file.path] = $true
        if ($file.beforeSha256) { Assert-DevReleaseHash $JarvisRoot $file.path $file.beforeSha256 }
        elseif (Test-Path -LiteralPath (Get-DevBundlePath $JarvisRoot $file.path)) { throw "New Web source already exists: $($file.path)" }
    }
    foreach ($file in Get-ChildItem -LiteralPath (Join-Path $JarvisRoot 'jarvis-web/src') -Recurse -File) {
        $relative = $file.FullName.Substring($JarvisRoot.Length + 1).Replace('\','/')
        if (-not $known.ContainsKey($relative)) { throw "Web source added since packaging: $relative. Rebuild the UI; no overwrite allowed." }
    }
    $entries = @(Read-DevJsonArray (Join-Path $Release.directory 'source-manifest.json'))
    $patch = [IO.File]::ReadAllText((Join-Path $Release.directory 'source.patch'))
    $headers = @([regex]::Matches($patch, '(?m)^diff --git a/(.+) b/\1\r?$') | ForEach-Object { $_.Groups[1].Value })
    if ($headers.Count -ne $entries.Count) { throw 'Source patch/file inventory count differs.' }
    $seen = @{}
    foreach ($entry in $entries) {
        if ($entry.path -cnotmatch '^(?:README\.md|pom\.xml|(?:scripts|tests|docs|jarvis-server|jarvis-agent|jarvis-web|jarvis-desktop|jarvis-shared/src)/.+)$' -or $entry.path -notin $headers -or $seen.ContainsKey($entry.path)) {
            throw "Unexpected source patch path: $($entry.path)"
        }
        $seen[$entry.path] = $true
        $destination = Get-DevBundlePath $JarvisRoot $entry.path
        $isDeleted = ($entry.PSObject.Properties['deleted'] -and $entry.deleted -eq $true)
        if ($isDeleted) {
            if ($entry.afterSha256) { throw "Deleted source entry must not have afterSha256: $($entry.path)" }
            if (-not $entry.beforeSha256) { throw "Deleted source entry missing beforeSha256: $($entry.path)" }
            Assert-DevReleaseHash $JarvisRoot $entry.path $entry.beforeSha256
        } else {
            Assert-DevReleaseHash $Release.directory "source/$($entry.path)" $entry.afterSha256
            if ($entry.beforeSha256) {
                Assert-DevReleaseHash $JarvisRoot $entry.path $entry.beforeSha256
            } elseif (Test-Path -LiteralPath $destination) { throw "New source file already exists: $($entry.path). Rebase the bundle; no overwrite allowed." }
        }
    }
    # An assets-only release has no source mutations. It still verifies the full
    # Web baseline above; non-empty/unlisted patch content must never be skipped.
    if ($entries.Count -eq 0) {
        if (-not [string]::IsNullOrWhiteSpace($patch)) { throw 'Empty source inventory must have an empty patch.' }
        return
    }
    $git = Get-Command git.exe -ErrorAction Stop
    $output = & $git.Source -c "safe.directory=$($JarvisRoot.Replace('\','/'))" -C $JarvisRoot apply --check -- (Join-Path $Release.directory 'source.patch') 2>&1
    if ($LASTEXITCODE -ne 0) { throw "Source patch does not apply cleanly: $($output -join ' ')" }
    $entries
}

function Get-DevDesktopAssetPaths {
    # Only executable-adjacent Angular roots used by this workspace's native shell.
    $candidates = @((Join-Path $JarvisRoot 'jarvis-desktop/angular'))
    $localRoot = Join-Path $JarvisRoot '.local'
    if (Test-Path -LiteralPath $localRoot -PathType Container) {
        foreach ($item in Get-ChildItem -LiteralPath $localRoot -Directory -Filter 'desktop-*' -ErrorAction SilentlyContinue) {
            if (Test-Path -LiteralPath (Join-Path $item.FullName 'JARVIS.exe')) { $candidates += Join-Path $item.FullName 'angular' }
        }
    }
    @($candidates | Where-Object { Test-Path -LiteralPath $_ -PathType Container } | Select-Object -Unique)
}

function Get-DevDesktopExePaths {
    $candidates = @()
    $targetExe = Join-Path $JarvisRoot 'jarvis-desktop/src-tauri/target/release/JARVIS.exe'
    if (Test-Path -LiteralPath $targetExe -PathType Leaf) { $candidates += $targetExe }
    $localRoot = Join-Path $JarvisRoot '.local'
    if (Test-Path -LiteralPath $localRoot -PathType Container) {
        foreach ($item in Get-ChildItem -LiteralPath $localRoot -Directory -Filter 'desktop-*' -ErrorAction SilentlyContinue) {
            $exe = Join-Path $item.FullName 'JARVIS.exe'
            if (Test-Path -LiteralPath $exe -PathType Leaf) { $candidates += $exe }
        }
    }
    @($candidates | Select-Object -Unique)
}

function Backup-DevBundle($Release, [string]$Backup) {
    # The original database/JAR backup has already been verified by Backup-DevRelease.
    $entries = @(Assert-DevSourcePatch $Release)
    Copy-Item -LiteralPath $activeReleasePath -Destination (Join-Path $Backup 'active-release.json')
    Copy-Item -LiteralPath (Join-Path $Release.directory 'release.json') -Destination (Join-Path $Backup 'candidate-release.json')
    $files = @()
    foreach ($entry in $entries) {
        if ($entry.beforeSha256) {
            $target = Join-Path $Backup "source/$($entry.path)"
            $null = New-Item -ItemType Directory -Force -Path (Split-Path $target -Parent)
            Copy-Item -LiteralPath (Join-Path $JarvisRoot $entry.path) -Destination $target
            Assert-DevReleaseHash $Backup "source/$($entry.path)" $entry.beforeSha256
        }
        $files += $entry
    }
    ConvertTo-Json -InputObject @($files) -Depth 5 | Set-Content -LiteralPath (Join-Path $Backup 'source-state.json') -Encoding UTF8
    $assets = @(); $number = 0
    foreach ($path in @(Get-DevDesktopAssetPaths)) {
        $null = Get-DevBundlePath $JarvisRoot $path.Substring($JarvisRoot.Length + 1).Replace('\','/')
        $name = "angular-$number"
        Copy-Item -LiteralPath $path -Destination (Join-Path $Backup $name) -Recurse
        foreach ($file in Get-ChildItem -LiteralPath $path -File -Recurse) {
            $relative = $file.FullName.Substring($path.Length + 1).Replace('\','/')
            Assert-DevReleaseHash (Join-Path $Backup $name) $relative (Get-DevHash $file.FullName)
        }
        $assets += [pscustomobject]@{ destination = $path; backup = $name }
        $number++
    }
    ConvertTo-Json -InputObject @($assets) -Depth 4 | Set-Content -LiteralPath (Join-Path $Backup 'angular-state.json') -Encoding UTF8
    $desktopExes = @(); $exeNumber = 0
    if ($Release.desktopExeUnchanged -eq $false -and $Release.desktopArtifact) {
        foreach ($exePath in @(Get-DevDesktopExePaths)) {
            $null = Get-DevBundlePath $JarvisRoot $exePath.Substring($JarvisRoot.Length + 1).Replace('\','/')
            $exeName = "desktop-$exeNumber.exe"
            Copy-Item -LiteralPath $exePath -Destination (Join-Path $Backup $exeName)
            Assert-DevReleaseHash $Backup $exeName (Get-DevHash $exePath)
            $desktopExes += [pscustomobject]@{ destination = $exePath; backup = $exeName }
            $exeNumber++
        }
    }
    ConvertTo-Json -InputObject @($desktopExes) -Depth 4 | Set-Content -LiteralPath (Join-Path $Backup 'desktop-state.json') -Encoding UTF8
    # Back up other launcher scripts too; keys, .env and credentials are deliberately excluded.
    Copy-Item -LiteralPath (Join-Path $JarvisRoot 'scripts') -Destination (Join-Path $Backup 'launcher-scripts') -Recurse
    foreach ($relative in @('jarvis-server/src','jarvis-agent/src','jarvis-web/src','jarvis-desktop/src-tauri/src',
        'pom.xml','jarvis-server/pom.xml','jarvis-agent/pom.xml','jarvis-web/angular.json','jarvis-web/package.json',
        'jarvis-web/package-lock.json','README.md','jarvis.cmd','nexa.cmd')) {
        $source = Get-DevBundlePath $JarvisRoot $relative
        if (Test-Path -LiteralPath $source) {
            $target = Join-Path $Backup "full-source/$relative"
            $null = New-Item -ItemType Directory -Force -Path (Split-Path $target -Parent)
            Copy-Item -LiteralPath $source -Destination $target -Recurse
        }
    }
    $inventory = @(Get-ChildItem -LiteralPath $Backup -File -Recurse | ForEach-Object {
        [pscustomobject]@{path=$_.FullName.Substring($Backup.Length + 1).Replace('\','/'); sha256=(Get-DevHash $_.FullName)}
    })
    $inventory | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $Backup 'backup-files.json') -Encoding UTF8
    foreach ($entry in $inventory) { Assert-DevReleaseHash $Backup $entry.path $entry.sha256 }
    [pscustomobject]@{ release=$Release.id; schema=(Get-DevSchema); createdAt=[DateTime]::UtcNow.ToString('o'); sourceFiles=$files.Count; desktopAssetRoots=$assets.Count; verifiedBackupFiles=$inventory.Count } |
        ConvertTo-Json | Set-Content -LiteralPath (Join-Path $Backup 'backup-complete.json') -Encoding UTF8
}

function Assert-DevDesktopClosed {
    $rootPattern = [regex]::Escape($JarvisRoot.TrimEnd('\') + '\')
    $running = @(Get-CimInstance Win32_Process -Filter "Name='JARVIS.exe' OR Name='NEXA.exe'" |
        Where-Object { $_.ExecutablePath -match "^$rootPattern" })
    if ($running.Count) { throw 'Close NEXA Desktop before updating its Angular assets. No source or database changes made.' }
}

function Stop-DevWeb {
    foreach ($process in @(Get-JarvisWebProcess)) {
        $handle = Get-Process -Id $process.ProcessId -ErrorAction Stop
        $null = $handle.Handle
        if (@(Get-JarvisWebProcess | Where-Object ProcessId -EQ $handle.Id).Count -and -not $handle.HasExited) {
            $handle.Kill()
            if (-not $handle.WaitForExit(10000)) { throw 'Angular process did not stop.' }
        }
    }
}

function Install-DevBundleFiles($Release, [string]$Backup) {
    $entries = @(Assert-DevSourcePatch $Release)
    # git --check validates patch compatibility. Copy exact reviewed bytes, avoiding EOL conversion.
    foreach ($entry in $entries) {
        $target = Get-DevBundlePath $JarvisRoot $entry.path
        $isDeleted = ($entry.PSObject.Properties['deleted'] -and $entry.deleted -eq $true)
        if ($isDeleted) {
            if (Test-Path -LiteralPath $target -PathType Leaf) { Remove-Item -LiteralPath $target -Force }
        } else {
            $null = New-Item -ItemType Directory -Force -Path (Split-Path $target -Parent)
            Copy-Item -LiteralPath (Join-Path $Release.directory "source/$($entry.path)") -Destination $target -Force
            Assert-DevReleaseHash $JarvisRoot $entry.path $entry.afterSha256
        }
    }
    foreach ($asset in @(Read-DevJsonArray (Join-Path $Backup 'angular-state.json'))) {
        $destination = [string]$asset.destination
        $null = Get-DevBundlePath $JarvisRoot $destination.Substring($JarvisRoot.Length + 1).Replace('\','/')
        $old = "$destination.pre-$($Release.sequence)-$([Guid]::NewGuid().ToString('N'))"
        Move-Item -LiteralPath $destination -Destination $old
        Copy-Item -LiteralPath (Join-Path $Release.directory 'angular') -Destination $destination -Recurse
        foreach ($file in @(Read-DevJsonArray (Join-Path $Release.directory 'bundle-files.json')) | Where-Object { $_.path.StartsWith('angular/') }) {
            Assert-DevReleaseHash $destination $file.path.Substring(8) $file.sha256
        }
    }
    if ($Release.desktopExeUnchanged -eq $false -and $Release.desktopArtifact) {
        $desktopState = Join-Path $Backup 'desktop-state.json'
        if (Test-Path -LiteralPath $desktopState -PathType Leaf) {
            foreach ($desktopEntry in @(Read-DevJsonArray $desktopState)) {
                $destExe = [string]$desktopEntry.destination
                $null = Get-DevBundlePath $JarvisRoot $destExe.Substring($JarvisRoot.Length + 1).Replace('\','/')
                Set-DevArtifact (Join-Path $Release.directory $Release.desktopArtifact) $destExe $Release.desktopSha256
            }
        }
    }
}
