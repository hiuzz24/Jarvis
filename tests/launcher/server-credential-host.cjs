// Synthetic DPAPI fixture; no Java, database, cloud request or real credential.
const fs=require('node:fs'),path=require('node:path'),cp=require('node:child_process'),assert=require('node:assert/strict');
const root=path.resolve(process.env.NEXA_TEST_SOURCE_ROOT||path.join(__dirname,'../..'));
const scratch=path.resolve(process.env.NEXA_TEST_OUTPUT||path.join(root,'.local','credential-host-'+Date.now()));
assert.ok(scratch.toLowerCase().startsWith('d:\\jarvis\\.local\\'));
fs.mkdirSync(scratch,{recursive:true});
const fixtureKey='fixture_credential_roundtrip_not_real',password='fixture_password_not_real';
const ps7=process.env.NEXA_TEST_PWSH;assert.ok(ps7&&fs.existsSync(ps7),'Explicit current PowerShell7 executable required');
const ps5='C:/Windows/System32/WindowsPowerShell/v1.0/powershell.exe';
const fixture=path.join(scratch,'fixture');fs.mkdirSync(path.join(fixture,'scripts'),{recursive:true});
fs.mkdirSync(path.join(fixture,'jarvis-server/target'),{recursive:true});fs.writeFileSync(path.join(fixture,'jarvis-server/target/jarvis-server-0.0.1.jar'),'not an executable fixture');
fs.mkdirSync(path.join(fixture,'.local/secrets'),{recursive:true});fs.mkdirSync(path.join(fixture,'infra'),{recursive:true});
fs.writeFileSync(path.join(fixture,'infra/.env'),'POSTGRES_PASSWORD='+password+'\n');
fs.copyFileSync(path.join(root,'scripts/common.ps1'),path.join(fixture,'scripts/common.ps1'));
const source=process.env.NEXA_TEST_SERVER_SCRIPT||path.join(root,'scripts/start-server.ps1');let script=fs.readFileSync(source,'utf8');
const launch=/^[ \t]*& \(Get-JarvisJava\) -jar \$jar[^\r\n]*/m;assert.match(script,launch,'Actual server launch seam must be unique');
script=script.replace(launch,'        if (Get-Command Write-ServerLine -ErrorAction SilentlyContinue) { Write-ServerLine ("fixture: " + $env:DEEPSEEK_API_KEY + " " + $env:POSTGRES_PASSWORD) }\n        Write-Output "CREDENTIALS_READY"\n        $global:LASTEXITCODE=0');
fs.writeFileSync(path.join(fixture,'scripts/start-server.ps1'),script);
const generation=path.join(scratch,'fixture-key.ps1');fs.writeFileSync(generation,"param([string]$Target)\nImport-Module (Join-Path $PSHOME 'Modules/Microsoft.PowerShell.Security/Microsoft.PowerShell.Security.psd1') -ErrorAction Stop\n$secret=ConvertTo-SecureString '"+fixtureKey+"' -AsPlainText -Force\ntry { [IO.File]::WriteAllText($Target,(ConvertFrom-SecureString $secret),[Text.Encoding]::ASCII) } finally { $secret.Dispose() }\n");
const env={...process.env,POSTGRES_PASSWORD:password,DEEPSEEK_API_KEY:'',GROQ_API_KEY:'',PSModulePath:path.join(path.dirname(ps7),'Modules')+';'+(process.env.PSModulePath||'')};
let generated=cp.spawnSync(ps7,['-NoProfile','-File',generation,'-Target',path.join(fixture,'.local/secrets/deepseek-key.dpapi')],{env,windowsHide:true,encoding:'utf8'});assert.equal(generated.status,0,'Synthetic encryption failed');
const results=[];
for(const [host,exe]of [['WindowsPowerShell5.1',ps5],['PowerShell7',ps7]]){
 const run=cp.spawnSync(exe,['-NoProfile','-ExecutionPolicy','Bypass','-File',path.join(fixture,'scripts/start-server.ps1'),'-Cloud'],{env,windowsHide:true,encoding:'utf8',timeout:20000});
 const text=(run.stdout||'')+(run.stderr||'');assert.equal(run.status,0,host+' credential loader failed: '+text.replaceAll(fixtureKey,'<REDACTED>').replaceAll(password,'<REDACTED>'));
 assert.match(text,/CREDENTIALS_READY/);assert.ok(!text.includes(fixtureKey)&&!text.includes(password),'Console credential leaked');
 const logs=fs.readdirSync(path.join(fixture,'.local/runtime')).filter(x=>x.startsWith('server-'));assert.ok(logs.length>0,'Startup log missing');
 for(const name of logs){const text=fs.readFileSync(path.join(fixture,'.local/runtime',name),'utf8');assert.ok(!text.includes(fixtureKey)&&!text.includes(password),'Startup log credential leaked');assert.match(text,/<REDACTED>/);}
 results.push({host,credentialRoundTrip:true,redaction:true,javaLaunched:false});
}
fs.writeFileSync(path.join(scratch,'result.json'),JSON.stringify({pass:true,results},null,2));console.log(JSON.stringify({pass:true,results}));
