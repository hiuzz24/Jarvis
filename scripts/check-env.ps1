$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

$failed = $false
try {
    $jdk = Get-JarvisJdk
    Write-Host "JDK 21: $jdk"
    & (Join-Path $jdk 'bin\java.exe') -version
} catch {
    Write-Warning $_.Exception.Message
    $failed = $true
}

foreach ($command in @('node.exe', 'npm.cmd')) {
    if (Get-Command $command -ErrorAction SilentlyContinue) {
        & $command --version
        if ($LASTEXITCODE -ne 0) { $failed = $true }
    } else {
        Write-Warning "$command not found."
        $failed = $true
    }
}

if (Get-Command docker.exe -ErrorAction SilentlyContinue) {
    docker.exe version
    if ($LASTEXITCODE -ne 0) { $failed = $true }
    docker.exe compose version
    if ($LASTEXITCODE -ne 0) { $failed = $true }
} else {
    Write-Warning 'docker.exe not found. Compose database checks require Docker with the Compose plugin.'
    $failed = $true
}

if ($failed) { exit 1 }
