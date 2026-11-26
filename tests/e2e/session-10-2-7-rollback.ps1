
param([Parameter(Mandatory)][string]$PreviousServerJar,[string]$EvidenceRoot='')
$ErrorActionPreference='Stop'
$root=Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$work=if($EvidenceRoot){$EvidenceRoot}else{Join-Path $root '.local\gemini-rollback'}
$null=New-Item -ItemType Directory $work -Force
$stamp=[Guid]::NewGuid().ToString('N').Substring(0,10)
$db1="gemini_upgrade_$stamp"
$db2="gemini_restore_$stamp"
$docker=(Get-Command docker.exe).Source
$container='jarvis-session082-test-postgres-1'
$java=Join-Path $env:JAVA_HOME 'bin\java.exe'
$old=Join-Path $work 'v12.jar'
Copy-Item -LiteralPath $PreviousServerJar -Destination $old -Force
$candidate=Join-Path $root 'jarvis-server\target\jarvis-server-0.0.1.jar'
$port=18177
$env:SPRING_DATASOURCE_USERNAME='jarvis'
$env:SPRING_DATASOURCE_PASSWORD=$env:JARVIS_TEST_DB_PASSWORD
$env:SPRING_FLYWAY_SCHEMAS='public'
$env:JARVIS_AI_PROVIDER='mock'
$env:QWEN_ENABLED='false'
$env:QWEN_API_KEY=$null
$env:GEMINI_API_KEY=$null
function Run-Db([string[]]$Arguments){
 & $docker exec $container @Arguments
 if($LASTEXITCODE -ne 0){throw 'Isolated database command failed'}
}
function Launch([string]$Jar,[string]$Database,[string]$Label){
 $env:SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:55440/$Database"
 $p=Start-Process -FilePath $java -ArgumentList @('-jar', $Jar, "--server.port=$port") -PassThru -WindowStyle Hidden -RedirectStandardOutput "$work\$Label.out.log" -RedirectStandardError "$work\$Label.err.log"
 for($i=0;$i -lt 100;$i++){
  if($p.HasExited){throw "Isolated $Label server exited"}
  try{if((Invoke-RestMethod "http://127.0.0.1:$port/api/v1/health" -TimeoutSec 1).status -eq 'UP'){return $p}}catch{}
  Start-Sleep -Milliseconds 250
 }
 throw "Isolated $Label health timed out"
}
function Stop-Owned($p){if($p -and !$p.HasExited){Stop-Process -Id $p.Id -Force;$null=$p.WaitForExit(10000)}}
$p=$null
try{
 Run-Db @('createdb','-U','jarvis','-T','template0',$db1)
 $p=Launch $old $db1 'before-v12'
 Run-Db @('psql','-X','-w','-U','jarvis','-d',$db1,'-v','ON_ERROR_STOP=1','-c',"CREATE TABLE migration_probe(id integer PRIMARY KEY,value text);INSERT INTO migration_probe VALUES(1,'preserved');")
 $dump="/tmp/gemini-$stamp.dump"
 Run-Db @('pg_dump','-U','jarvis','-d',$db1,'-Fc','-f',$dump)
 & $docker cp "${container}:$dump" "$work\v12.dump"
 if($LASTEXITCODE -ne 0){throw 'Isolated dump copy failed'}
 Stop-Owned $p;$p=$null
 $p=Launch $candidate $db1 'candidate-v13'
 $version=& $docker exec $container psql -X -w -U jarvis -d $db1 -At -c 'SELECT max(version::int) FROM flyway_schema_history'
 if($version.Trim() -ne '13'){throw 'V13 migration was not applied'}
 $probe=& $docker exec $container psql -X -w -U jarvis -d $db1 -At -c 'SELECT value FROM migration_probe WHERE id=1'
 if($probe.Trim() -ne 'preserved'){throw 'Upgrade lost probe data'}
 Stop-Owned $p;$p=$null
 Run-Db @('createdb','-U','jarvis','-T','template0',$db2)
 Run-Db @('pg_restore','-U','jarvis','-d',$db2,'--exit-on-error',$dump)
 $p=Launch $old $db2 'restored-v12'
 $version=& $docker exec $container psql -X -w -U jarvis -d $db2 -At -c 'SELECT max(version::int) FROM flyway_schema_history'
 if($version.Trim() -ne '12'){throw 'Restored schema is not V12'}
 $probe=& $docker exec $container psql -X -w -U jarvis -d $db2 -At -c 'SELECT value FROM migration_probe WHERE id=1'
 if($probe.Trim() -ne 'preserved'){throw 'Restore lost probe data'}
 "ISOLATED_V12_V13_MIGRATION_AND_V12_RESTORE_PASS databases=$db1,$db2"
}finally{Stop-Owned $p}
