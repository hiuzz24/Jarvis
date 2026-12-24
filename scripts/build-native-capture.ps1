param([Parameter(Mandatory=$true)][string]$OutputDirectory,[switch]$RunTests)
$ErrorActionPreference='Stop'
$repoRoot=Split-Path -Parent $PSScriptRoot
$repoFull=[IO.Path]::GetFullPath($repoRoot).TrimEnd('\','/')
$outFull=[IO.Path]::GetFullPath($OutputDirectory)
if(-not $outFull.StartsWith($repoFull+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Native build output must remain inside this repository.'}
New-Item -ItemType Directory -Force -Path $outFull,"$outFull/tmp" | Out-Null
$tc=Join-Path $repoRoot '.local/toolchains'
$env:CARGO_HOME="$tc/cargo";$env:RUSTUP_HOME="$tc/rustup"
$env:PATH="$tc/rustup/toolchains/stable-x86_64-pc-windows-msvc/bin;$env:PATH"
$env:TEMP="$outFull/tmp";$env:TMP=$env:TEMP
$env:CARGO_TARGET_DIR="$outFull/target";$env:CARGO_BUILD_JOBS='2';$env:CARGO_INCREMENTAL='0'
$vars=& cmd.exe /d /c ('"'+$tc+'/msvc/VC/Auxiliary/Build/vcvars64.bat" >nul 2>&1 && set')
foreach($entry in $vars){$eq=$entry.IndexOf('=');if($eq -gt 0){[Environment]::SetEnvironmentVariable($entry.Substring(0,$eq),$entry.Substring($eq+1),'Process')}}
Set-Location -LiteralPath (Join-Path $repoRoot 'jarvis-agent/native-capture')
if($RunTests){& cargo.exe test --offline --locked *> "$outFull/test.log";if($LASTEXITCODE -ne 0){throw 'Native unit tests failed; see test.log.'}}
& cargo.exe build --offline --locked --release --lib --message-format=json 1> "$outFull/build-events.jsonl" 2> "$outFull/build.log"
if($LASTEXITCODE -ne 0){Get-Content "$outFull/build.log" -Tail 18;throw 'Native capture build failed.'}
$artifact=$null
foreach($line in Get-Content "$outFull/build-events.jsonl"){
 $item=$line | ConvertFrom-Json
 if($item.reason -eq 'compiler-artifact' -and $item.target.name -eq 'nexa_dxgi_capture'){
  foreach($file in $item.filenames){if($file.EndsWith('.dll')){$artifact=$file}}
 }
}
if(-not $artifact -or -not (Test-Path -LiteralPath $artifact)){throw 'Cargo did not report the DXGI library artifact.'}
$library=Join-Path $outFull 'nexa_dxgi_capture.dll'
Copy-Item -LiteralPath $artifact -Destination $library
@{library=$library;sha256=(Get-FileHash -LiteralPath $library -Algorithm SHA256).Hash;source='jarvis-agent/native-capture';profile='release';networkUploads=0;inputActions=0}|ConvertTo-Json|Set-Content -LiteralPath "$outFull/native-build.json" -Encoding utf8
Write-Output "Built $library"