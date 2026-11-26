const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path'),{spawn}=require('node:child_process'),{randomUUID}=require('node:crypto');
const {chromium}=require('playwright-core');
const {until,stop}=require('./windows-harness.cjs');
const src=path.resolve(__dirname,'../..'), output=path.resolve(src,'../evidence/native-e2e');
const base='http://127.0.0.1:18114', origin='http://127.0.0.1:8080', debug='http://127.0.0.1:19314';
const schema='session11a_'+randomUUID().replaceAll('-','');
const java=path.join(process.env.JAVA_HOME,'bin/java.exe');
const env={...process.env,SPRING_DATASOURCE_URL:'jdbc:postgresql://127.0.0.1:55452/jarvis?currentSchema='+schema,SPRING_FLYWAY_SCHEMAS:schema,SPRING_DATASOURCE_USERNAME:'jarvis',SPRING_DATASOURCE_PASSWORD:process.env.NEXA_TEST_DB_PASSWORD,QWEN_ENABLED:'false',QWEN_API_KEY:'',QWEN_TTS_API_KEY:'',GEMINI_API_KEY:'',GOOGLE_API_KEY:''};
fs.mkdirSync(output,{recursive:true});
function run(bin,args,where,environment,name){const fd=fs.openSync(path.join(output,name+'.log'),'w');try{return spawn(bin,args,{cwd:where,env:environment,windowsHide:true,stdio:['ignore',fd,fd]});}finally{fs.closeSync(fd);}}
function start(jar,name){return run(java,['-jar',jar,'--server.port=18114'],src,env,name);}
async function healthy(child){await until(async()=>{assert.equal(child.exitCode,null);return (await fetch(base+'/api/v1/health').catch(()=>null))?.ok;},'isolated backend',60000);}
async function runAll(){
 let server,app,cdp,api;
 try{
  for(const url of [base,origin,debug])assert.equal(await fetch(url,{signal:AbortSignal.timeout(1000)}).then(()=>true,()=>false),false,'Port already occupied: '+url);
  const pw=path.join(process.env.SystemRoot,'System32/WindowsPowerShell/v1.0/powershell.exe');
  const oldApi=await require('playwright-core').request.newContext();
  server=start('D:/jarvis/.local/nexa-sentient-production-ui/jarvis-server-0.0.1.jar','v13');await healthy(server);
  const credentials={username:'session11a-qa',password:randomUUID()};
  const mutate=async(api,root,method,endpoint,data)=>{const csrf=await (await api.get(root+'/api/v1/auth/csrf')).json();return api.fetch(root+'/api/v1'+endpoint,{method,data,headers:{...(root===origin?{Origin:root}:{}),[csrf.headerName]:csrf.token}});};
  assert.equal((await mutate(oldApi,base,'POST','/setup/owner',credentials)).status(),201);
  await oldApi.dispose();await stop(server);
  server=start(path.join(src,'jarvis-server/target/jarvis-server-0.0.1.jar'),'v14');await healthy(server);
  const fixture=fs.mkdtempSync(path.join(output,'desktop-'));fs.mkdirSync(path.join(fixture,'scripts'));
  fs.writeFileSync(path.join(fixture,'scripts/start-dev.ps1'),'param([switch]$Desktop,[switch]$NoBrowser)\r\nif ((Invoke-RestMethod "'+base+'/api/v1/health" -TimeoutSec 3).status -ne "UP") {exit 1}\r\nexit 0');
  const started=Date.now();
  app=run(path.join(src,'jarvis-desktop/src-tauri/target/release/JARVIS.exe'),[],fixture,{...env,JARVIS_DESKTOP_ROOT:fixture,JARVIS_DESKTOP_API_PORT:'18114',JARVIS_DESKTOP_PREFS_DIR:fixture,WEBVIEW2_USER_DATA_FOLDER:path.join(fixture,'webview'),WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS:'--remote-debugging-port=19314'},'desktop');
  await until(async()=>(await fetch(debug+'/json/version').catch(()=>null))?.ok,'WebView2',30000);
  cdp=await chromium.connectOverCDP(debug);const context=cdp.contexts()[0];
  await until(()=>context.pages().some(p=>p.url().startsWith(origin)&&!p.url().includes('/ambient')),'Workspace surface',15000);
  const page=context.pages().find(p=>p.url().startsWith(origin)&&!p.url().includes('/ambient'));
  await until(async()=>(await context.request.get(origin+'/api/v1/health')).status()===200,'native gateway ready',25000);
  page.on('response',r=>{if(r.url().endsWith('/auth/login'))console.log('LOGIN_HTTP='+r.status());});
  await page.goto(origin+'/login');await page.locator('input[autocomplete=username]').fill(credentials.username);
  await page.locator('input[autocomplete=current-password]').fill(credentials.password);await page.locator('button[type=submit]').click();
  await page.waitForURL(u=>u.pathname!='/login',{timeout:15000});
  api=context.request;assert.equal((await api.get(origin+'/api/v1/auth/me')).status(),200);
  await page.screenshot({path:path.join(output,'workspace.png')});
  const scope='message,recent-provider-context,tool-catalog,verified-results';
  assert.equal(await page.evaluate(async dataScope => {
    const csrf=await (await fetch('/api/v1/auth/csrf')).json();
    return (await fetch('/api/v1/cloud-consents/gemini',{method:'PUT',headers:{'Content-Type':'application/json',[csrf.headerName]:csrf.token},
      body:JSON.stringify({mode:'ALWAYS',policyVersion:'cloud-text-v1',dataScope})})).status;
  },scope),200);
  const settings=await (await api.get(origin+'/api/v1/cloud-consents')).json();
  assert.equal(settings.find(x=>x.provider==='gemini').mode,'ALWAYS');assert.equal(settings.find(x=>x.provider==='qwen').mode,'ASK');
  const switchResult=await page.evaluate(async()=>{const r=await fetch('/_desktop/version');const token=r.headers.get('x-jarvis-desktop-token');return (await fetch('/_desktop/window?mode=voice',{method:'POST',headers:{'X-Jarvis-Desktop-Token':token}})).status;});
  assert.equal(switchResult,200);
  await until(()=>context.pages().some(p=>p.url().includes('/ambient')),'native Ambient',15000);
  const ambient=context.pages().find(p=>p!==page&&p.url().includes('/ambient'));
  await ambient.locator('nexa-ambient').waitFor({timeout:12000});
  assert.equal(new URL(page.url()).pathname,'/');assert.ok((ambient.viewportSize()?.width??await ambient.evaluate(()=>innerWidth))<=760);
  await ambient.screenshot({path:path.join(output,'ambient.png')});
  const metrics={schema,v13OwnerLoginOnV14:true,workspaceAndAmbientSeparate:true,desktopLaunchToLoginMs:Date.now()-started,realMicrophone:false,cloudCalls:0};
  fs.writeFileSync(path.join(output,'metrics.json'),JSON.stringify(metrics,null,2));console.log('NATIVE_WEBVIEW2_V13_V14_OWNER_CONSENT_AND_AMBIENT_PASS');
 }finally{if(cdp)await cdp.close().catch(()=>{});await stop(app);await stop(server);}
}
runAll().catch(e=>{console.error(e);process.exitCode=1;});