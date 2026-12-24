param(
    [Parameter(Mandatory)][ValidateSet('edge','brave')] [string]$Browser,
    [Parameter(Mandatory)] [string]$Executable
)
$ErrorActionPreference='Stop'
$xml=[xml](Get-Content 'jarvis-agent/target/surefire-reports/TEST-dev.jarvis.agent.tools.PersonalTabsTest.xml' -Raw)
$cp=($xml.testsuite.properties.property | Where-Object {$_.name -eq 'java.class.path'}).value
if (!$cp -or !$env:JAVA_HOME) {throw 'Run Agent tests with JDK 21 first'}
$dir=New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid().ToString()))
$previous=$env:CLASSPATH
try {
    $env:CLASSPATH="$($dir.FullName);$cp"
    & "$env:JAVA_HOME/bin/javac.exe" -proc:none -d $dir.FullName "$PSScriptRoot/fixtures/PlayingBridge.java"
    if ($LASTEXITCODE) {throw 'Fixture compilation failed'}
    node "$PSScriptRoot/playing-bridge.cjs" $Browser $Executable
    if ($LASTEXITCODE) {throw 'Bridge integration failed'}
} finally {
    $env:CLASSPATH=$previous
}
