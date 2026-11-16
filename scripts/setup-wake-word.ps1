$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

$version = '2.0.1'
$model = 'sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01'
$release = 'https://github.com/k2-fsa/sherpa-onnx/releases/download'
$cache = Join-Path $JarvisRoot '.local\wake-setup'
$models = Join-Path $JarvisRoot '.local\wake-models'
$null = New-Item -ItemType Directory -Path $cache, $models -Force

function Get-VerifiedAsset([string]$Tag, [string]$Name, [string]$Sha256) {
    $path = Join-Path $cache $Name
    if ((Test-Path -LiteralPath $path -PathType Leaf) -and (Get-FileHash -LiteralPath $path).Hash -eq $Sha256) {
        return $path
    }
    $download = Join-Path $cache ([Guid]::NewGuid().ToString('N') + '.download')
    try {
        & curl.exe --fail --silent --show-error --location --output $download "$release/$Tag/$Name"
        if ($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath $download).Hash -ne $Sha256) {
            throw "Download or checksum verification failed: $Name"
        }
        Move-Item -LiteralPath $download -Destination $path -Force
    } finally {
        if (Test-Path -LiteralPath $download) { Remove-Item -LiteralPath $download }
    }
    return $path
}

$artifacts = [ordered]@{
    'sherpa-onnx-jvm' = '8320E2457B6E38DD624FB619D3552E11EF78FFEB394622056126B16F2FD99D12'
    'sherpa-onnx-native-lib-win-x64' = '536F1C09025996A780B22F972B2E56E0E8B2064E1CEB534456EA7EBA0A6AE4CD'
}
$oldJavaHome = $env:JAVA_HOME
Push-Location $JarvisRoot
try {
    $env:JAVA_HOME = Get-JarvisJdk
    foreach ($artifact in $artifacts.Keys) {
        $jar = Get-VerifiedAsset "v$version" "$artifact-$version.jar" $artifacts[$artifact]
        & .\mvnw.cmd -B -ntp org.apache.maven.plugins:maven-install-plugin:3.1.4:install-file `
            "-Dfile=$jar" '-DgroupId=com.k2fsa.sherpa.onnx' "-DartifactId=$artifact" `
            "-Dversion=$version" '-Dpackaging=jar' '-DgeneratePom=true'
        if ($LASTEXITCODE -ne 0) { throw "Could not install $artifact into the local Maven repository." }
    }
} finally {
    $env:JAVA_HOME = $oldJavaHome
    Pop-Location
}

$archive = Get-VerifiedAsset 'kws-models' "$model.tar.bz2" 'F170013B4716E41B62B9BFD809687C207CEF798EF9BC6534D524E17AF9B6561A'
$files = @('encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx',
    'decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx',
    'joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx', 'tokens.txt', 'bpe.model', 'README.md')
$extract = Join-Path $cache ([Guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path $extract
$entries = @($files | ForEach-Object { "$model/$_" })
& tar.exe -xf $archive -C $extract @entries
if ($LASTEXITCODE -ne 0) { throw 'Could not extract the pinned wake word model.' }
$destination = Join-Path $models $model
$null = New-Item -ItemType Directory -Path $destination -Force
foreach ($file in $files) {
    Move-Item -LiteralPath (Join-Path $extract "$model/$file") -Destination (Join-Path $destination $file) -Force
}
Remove-Item -LiteralPath (Join-Path $extract $model)
Remove-Item -LiteralPath $extract
Write-Host "Wake word model installed at $destination"
