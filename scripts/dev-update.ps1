# Release directories are prepared locally. A manifest describes artifacts, never commands.
. (Join-Path $PSScriptRoot 'dev-release-bundle.ps1')
function Get-DevHash([string]$Path) {
    $stream = [IO.File]::OpenRead($Path)
    $digest = [Security.Cryptography.SHA256]::Create()
    try { [BitConverter]::ToString($digest.ComputeHash($stream)).Replace('-','') }
    finally { $digest.Dispose(); $stream.Dispose() }
}

function Get-DevRelease([int]$Schema) {
    $candidates = @(
        Get-ChildItem -LiteralPath (Join-Path $JarvisRoot '.local') -Directory -Filter 'session-*' -ErrorAction SilentlyContinue
        Get-ChildItem -LiteralPath (Join-Path $JarvisRoot '.local') -Directory -Filter 'nexa-*' -ErrorAction SilentlyContinue
    ) | Sort-Object FullName -Unique
    $releases = @(foreach ($directory in $candidates) {
        if ($directory.Attributes -band [IO.FileAttributes]::ReparsePoint) { continue }
        $manifest = Join-Path $directory.FullName 'release.json'
        if (-not (Test-Path -LiteralPath $manifest -PathType Leaf)) { continue }
        try {
            if ((Get-Item -LiteralPath $manifest).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Manifest reparse point.' }
            $release = Get-Content -LiteralPath $manifest -Raw | ConvertFrom-Json
            Assert-DevReleaseManifest $release $directory.FullName $Schema
            $release | Add-Member -NotePropertyName directory -NotePropertyValue $directory.FullName
            $release
        } catch {
            Write-Warning "$($directory.Name): manifest hoac artifact khong hop le, bo qua. $($_.Exception.Message)"
        }
    })
    $ordered = @($releases | Sort-Object sequence -Descending)
    if ($ordered.Count -gt 1 -and $ordered[0].sequence -eq $ordered[1].sequence) {
        throw 'Nhieu ban staged trung thu tu phien ban. Kiem tra release.json.'
    }
    if (-not $ordered.Count) { return }
    $candidate = $ordered[0]
    if (Test-Path -LiteralPath $activeReleasePath -PathType Leaf) {
        $active = Get-Content -LiteralPath $activeReleasePath -Raw | ConvertFrom-Json
        if ((Get-DevHash $serverPath) -ne $active.serverSha256 -or (Get-DevHash $agentPath) -ne $active.agentSha256) {
            throw 'SHA-256 cua JAR hien tai khac active-release.json. Kiem tra ban cai truoc khi cap nhat.'
        }
        if ($active.sequence -ge $candidate.sequence) { return }
    }
    $candidate
}

function Set-DevArtifact([string]$Source, [string]$Destination, [string]$Hash) {
    $temporary = "$Destination.$([Guid]::NewGuid().ToString('N')).pending"
    try {
        Copy-Item -LiteralPath $Source -Destination $temporary
        if ((Get-DevHash $temporary) -ne $Hash) { throw 'Artifact SHA-256 mismatch.' }
        $replaced = "$temporary.replaced"
        [IO.File]::Replace($temporary, $Destination, $replaced)
        Remove-Item -LiteralPath $replaced
    } finally {
        if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary }
    }
}

function Stop-DevJar([string]$Jar) {
    foreach ($process in @(Get-JarvisJavaProcess $Jar)) {
        $handle = Get-Process -Id $process.ProcessId -ErrorAction SilentlyContinue
        if (-not $handle) { continue }
        # Open a process handle before rechecking the command line to avoid PID reuse.
        $null = $handle.Handle
        $identity = Get-JarvisJavaProcess $Jar | Where-Object { $_.ProcessId -eq $handle.Id }
        if ($identity -and -not $handle.HasExited) {
            $handle.Kill()
            if (-not $handle.WaitForExit(10000)) { throw "Tien trinh JARVIS $($handle.Id) chua dung." }
        }
    }
}

function Backup-DevRelease([string]$Backup) {
    $size = [long](Invoke-DevSql "SELECT pg_database_size(current_database())")
    $drive = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($Backup))
    $needed = 2 * $size + (Get-Item -LiteralPath $serverPath).Length + (Get-Item -LiteralPath $agentPath).Length + 128MB
    if ($drive.AvailableFreeSpace -lt $needed) { throw 'Khong du dung luong dia de sao luu an toan.' }
    $null = New-Item -ItemType Directory -Path $Backup
    $serverHash = Get-DevHash $serverPath
    $agentHash = Get-DevHash $agentPath
    Copy-Item -LiteralPath $serverPath -Destination (Join-Path $Backup 'server.jar')
    Copy-Item -LiteralPath $agentPath -Destination (Join-Path $Backup 'agent.jar')
    if ((Get-DevHash (Join-Path $Backup 'server.jar')) -ne $serverHash -or
        (Get-DevHash (Join-Path $Backup 'agent.jar')) -ne $agentHash) { throw 'Kiem tra SHA-256 backup JAR that bai.' }
    $dump = "/tmp/jarvis-$([Guid]::NewGuid().ToString('N')).dump"
    try {
        & $docker exec $dbContainer pg_dump -w -U $dbUser -d jarvis -Fc -f $dump 2>$null
        if ($LASTEXITCODE -ne 0) { throw 'pg_dump that bai.' }
        $contents = & $docker exec $dbContainer pg_restore --list $dump 2>$null
        if ($LASTEXITCODE -ne 0 -or -not ($contents -match 'TABLE DATA public flyway_schema_history ')) {
            throw 'Khong xac minh duoc noi dung backup PostgreSQL.'
        }
        & $docker exec $dbContainer pg_restore --file=/dev/null $dump 2>$null
        if ($LASTEXITCODE -ne 0) { throw 'Khong doc duoc toan bo backup PostgreSQL.' }
        $localDump = Join-Path $Backup 'jarvis.dump'
        # docker cp can report a successful transfer on stderr. Leave the native
        # streams attached so Windows PowerShell checks the exit code below.
        & $docker cp "${dbContainer}:${dump}" $localDump
        if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $localDump -PathType Leaf)) { throw 'Sao chep backup that bai.' }
        $remoteHash = & $docker exec $dbContainer sha256sum $dump 2>$null
        if ($LASTEXITCODE -ne 0 -or ($remoteHash -split '\s+')[0] -ne (Get-DevHash $localDump)) { throw 'Backup PostgreSQL SHA-256 mismatch.' }
    } finally {
        & $docker exec $dbContainer rm -f $dump 2>$null | Out-Null
    }
}

function Install-DevRelease($Release, [int]$Schema) {
    Assert-DevReleaseManifest $Release $Release.directory $Schema
    if ($Release.format -eq 2) {
        if (-not $script:ownerApprovedRelease -or $script:ownerApprovedRelease -cne $Release.id) { throw 'Owner confirmation required for the complete source/UI/database update.' }
        $null = Assert-DevSourcePatch $Release
        Assert-DevDesktopClosed
    }
    $backup = Join-Path $runtime ("backup-" + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
    $stage = 'backup'
    try {
        Backup-DevRelease $backup
        if ($Release.format -eq 2) { Backup-DevBundle $Release $backup }
        [IO.File]::WriteAllText($pendingUpdate, "$($Release.id) | Flyway $Schema | $backup")
        Write-DevPhase "Backup da kiem tra SHA-256: $backup"
        if ($Release.format -eq 2) { Stop-DevWeb }
        $stage = 'Server'
        Stop-DevJar $agentJar
        Stop-DevJar $serverJar
        Assert-DevPort $JarvisServerPort @()
        if ($Release.format -eq 2) {
            $stage = 'source and Angular assets'
            Install-DevBundleFiles $Release $backup
            $stage = 'Server'
        }
        Set-DevArtifact (Join-Path $Release.directory $Release.serverArtifact) $serverPath $Release.serverSha256
        Start-DevServer
        if ((Get-DevSchema) -ne $Release.migration) { throw 'Flyway khong dat phien ban trong manifest.' }
        $stage = 'Agent'
        $installPath = Join-Path $Release.directory $Release.agentArtifact
        if ((Get-DevHash $installPath) -ne $Release.agentSha256) { throw 'Agent SHA-256 mismatch.' }
        Start-DevAgent $installPath
        if ((Get-DevHash $agentPath) -ne $Release.agentSha256) { throw 'Agent da cai co SHA-256 khong dung.' }
        $stage = 'Desktop assets'
        if ($Release.format -eq 2) {
            foreach ($assets in @(Get-DevDesktopAssetPaths)) {
                if ((Get-DevHash (Join-Path $assets 'index.html')) -ne $Release.uiIndexSha256) {
                    throw 'Desktop UI index SHA-256 mismatch.'
                }
            }
        }
        $stage = 'active release'
        $temporary = "$activeReleasePath.pending"
        $activeFields = @('id','sequence','migration','serverSha256','agentSha256','uiIndexSha256','bundleFilesSha256','sourceManifestSha256')
        if ($Release.PSObject.Properties['desktopSha256'] -and $Release.desktopSha256) { $activeFields += 'desktopSha256' }
        $Release | Select-Object $activeFields |
            ConvertTo-Json | Set-Content -LiteralPath $temporary -Encoding UTF8
        Move-Item -LiteralPath $temporary -Destination $activeReleasePath -Force
        Remove-Item -LiteralPath $pendingUpdate
        Write-DevPhase "Cap nhat $($Release.id) thanh cong."
    } catch {
        if (Test-Path -LiteralPath $pendingUpdate) {
            try {
                if ($Release.format -eq 1 -and $Release.migration -eq $Schema -and (Get-DevSchema) -eq $Schema) {
                    Stop-DevJar $agentJar
                    Stop-DevJar $serverJar
                    $oldServer = Join-Path $backup 'server.jar'
                    $oldAgent = Join-Path $backup 'agent.jar'
                    Set-DevArtifact $oldServer $serverPath (Get-DevHash $oldServer)
                    Set-DevArtifact $oldAgent $agentPath (Get-DevHash $oldAgent)
                    Remove-Item -LiteralPath $pendingUpdate
                    Write-DevPhase 'Da khoi phuc hai JAR tu backup cung phien ban Flyway.'
                }
            } catch { Write-Warning 'Khoi phuc JAR that bai. Giu lai backup va dau cap nhat dang do.' }
        }
        throw "Cap nhat that bai o buoc $stage. $($_.Exception.Message) Backup: $backup"
    }
}


