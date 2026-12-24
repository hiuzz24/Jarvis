$JarvisRoot = Split-Path -Parent $PSScriptRoot
$JarvisServerPort = 8081
$JarvisWebPort = 4210

function Get-JarvisJava {
    $bundled = $env:JARVIS_DESKTOP_JAVA_HOME
    if ($bundled) {
        if ($bundled.StartsWith('\\?\')) { $bundled = $bundled.Substring(4) }
        $java = [IO.Path]::Combine($bundled, 'bin\java.exe')
        if (-not (Test-Path -LiteralPath $java -PathType Leaf) -or
            ((& $java --version | Out-String) -notmatch '\b21(?:\.|\s)')) {
            throw 'Bundled JARVIS Java 21 runtime is invalid.'
        }
        return $java
    }
    Join-Path (Get-JarvisJdk) 'bin\java.exe'
}

function Get-JarvisJdk {
    $candidates = @($env:JARVIS_JAVA_HOME, $env:JAVA_HOME)
    $javac = Get-Command javac.exe -ErrorAction SilentlyContinue
    if ($javac) {
        $candidates += Split-Path -Parent (Split-Path -Parent $javac.Source)
    }

    $programFiles = [Environment]::GetFolderPath('ProgramFiles')
    $userProfile = [Environment]::GetFolderPath('UserProfile')
    $localAppData = [Environment]::GetFolderPath('LocalApplicationData')
    $jdkParents = @(
        (Join-Path $programFiles 'Java'),
        (Join-Path $programFiles 'Eclipse Adoptium'),
        (Join-Path $programFiles 'Microsoft'),
        (Join-Path $userProfile '.jdks')
    )
    foreach ($directory in $jdkParents) {
        $candidates += Get-ChildItem -LiteralPath $directory -Directory -ErrorAction SilentlyContinue |
            Select-Object -ExpandProperty FullName
    }

    $ideParents = @(
        (Join-Path $programFiles 'JetBrains'),
        (Join-Path $programFiles 'Android'),
        (Join-Path $localAppData 'JetBrains\Toolbox\apps')
    )
    foreach ($directory in $ideParents) {
        $candidates += Get-ChildItem -LiteralPath $directory -Directory -ErrorAction SilentlyContinue |
            ForEach-Object { Join-Path $_.FullName 'jbr' }
    }

    foreach ($candidate in ($candidates | Where-Object { $_ } | Select-Object -Unique)) {
        $compiler = Join-Path $candidate 'bin\javac.exe'
        if ((Test-Path -LiteralPath $compiler) -and
            (Test-Path -LiteralPath (Join-Path $candidate 'bin\java.exe')) -and
            ((& $compiler -version 2>&1 | Out-String) -match '^javac 21(?:\.|\s|$)')) {
            return $candidate
        }
    }

    throw 'JDK 21 not found. Set JARVIS_JAVA_HOME to a JDK 21 directory for this PowerShell session.'
}

function Import-JarvisDatabaseEnvironment {
    $dotenv = Join-Path $JarvisRoot 'infra\.env'
    if (Test-Path -LiteralPath $dotenv) {
        foreach ($line in Get-Content -LiteralPath $dotenv) {
            if ($line -match '^\s*(POSTGRES_USER|POSTGRES_PASSWORD|POSTGRES_PORT|POSTGRES_HOST)\s*=(.*)$') {
                $name = $Matches[1]
                $value = $Matches[2].Trim()
                if (-not [Environment]::GetEnvironmentVariable($name, 'Process')) {
                    [Environment]::SetEnvironmentVariable($name, $value, 'Process')
                }
            }
        }
    }

    if (-not $env:POSTGRES_PASSWORD) {
        throw 'Set POSTGRES_PASSWORD or copy infra\.env.example to infra\.env and set a local password.'
    }
}
