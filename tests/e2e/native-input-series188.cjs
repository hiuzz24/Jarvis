const fs=require('fs'),path=require('path'),assert=require('assert/strict'),{spawn,execFileSync}=require('child_process'),{createHash}=require('crypto');
const {chromium}=require('../../.local/mcp/node_modules/playwright-core');
(async()=>{
 let input='';for await(const chunk of process.stdin){input+=chunk;if(input.includes('\n'))break}const cfg=JSON.parse(input);
 const task=path.resolve(cfg.task),origin='http://127.0.0.1:8080',debugPort=19333;
 assert.ok(task.startsWith('D:\\jarvis\\.local\\')||task.startsWith('D:/jarvis/.local/'));
 for(const d of ['native-root/scripts','native-local','native-roaming','native-profile','native-prefs','native-tmp'])fs.mkdirSync(path.join(task,d),{recursive:true});
 fs.writeFileSync(path.join(task,'native-root/scripts/start-dev.ps1'),`$ErrorActionPreference='Stop'\n$h=Invoke-RestMethod 'http://127.0.0.1:${cfg.apiPort}/api/v1/health' -TimeoutSec 3\nif($h.status -ne 'UP'){exit 1}\nexit 0\n`);
 const env={...process.env,JARVIS_DESKTOP_ROOT:path.join(task,'native-root'),JARVIS_DESKTOP_API_PORT:String(cfg.apiPort),NEXA_DESKTOP_PORT:'8080',JARVIS_DESKTOP_PREFS_DIR:path.join(task,'native-prefs'),LOCALAPPDATA:path.join(task,'native-local'),APPDATA:path.join(task,'native-roaming'),WEBVIEW2_USER_DATA_FOLDER:path.join(task,'native-profile'),WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS:`--remote-debugging-port=${debugPort} --remote-debugging-address=127.0.0.1`,TEMP:path.join(task,'native-tmp'),TMP:path.join(task,'native-tmp')};
 const exe='D:/jarvis/.local/desktop-argon-installed/JARVIS.exe';
 const installed=JSON.parse(fs.readFileSync('D:/jarvis/.local/runtime/active-release.json','utf8'));
 const sha=p=>createHash('sha256').update(fs.readFileSync(p)).digest('hex');
 assert.equal(sha(exe),installed.desktopSha256.toLowerCase(),'Native binary must match active manifest');
 assert.equal(sha('D:/jarvis/.local/desktop-argon-installed/angular/index.html'),installed.uiIndexSha256.toLowerCase(),'UI must match active manifest');
 assert.ok(installed.id,'Active release identity required');
 const app=spawn(exe,[],{cwd:'D:/jarvis',env,windowsHide:true,stdio:'ignore'});let browser;
 try{
  const until=Date.now()+30000;let debugReady=false;
  while(Date.now()<until){if(app.exitCode!==null)throw Error('Native app exited '+app.exitCode);try{const res=await fetch(`http://127.0.0.1:${debugPort}/json/version`);if(res.ok){debugReady=true;break}}catch{}await new Promise(r=>setTimeout(r,100))}
  assert.ok(debugReady,'Native WebView debugging must be available');
  browser=await chromium.connectOverCDP(`http://127.0.0.1:${debugPort}`);
  let page;const deadline=Date.now()+20000;
  while(!page&&Date.now()<deadline){page=browser.contexts().flatMap(c=>c.pages()).find(p=>p.url().startsWith(origin)&&!p.url().includes('/overlay')&&!p.url().includes('tray-popover'));if(!page)await new Promise(r=>setTimeout(r,100))}
  assert.ok(page,'Actual native main WebView found');page.setDefaultTimeout(15000);
  await page.waitForURL(u=>!u.pathname.includes('_desktop/start'),{timeout:25000});
  const login=await page.evaluate(async c=>{const s=await(await fetch('/api/v1/auth/csrf')).json();const res=await fetch('/api/v1/auth/login',{method:'POST',headers:{'Content-Type':'application/json',[s.headerName]:s.token},body:JSON.stringify(c)});return res.status},cfg.credentials);
  assert.equal(login,200,'Synthetic owner must authenticate in real WebView');
  await page.goto(origin+'/');await page.locator('.skydive-stage').waitFor();
  const meta=await page.evaluate(async()=>await(await fetch('/build-meta.json')).json());assert.equal(meta.buildId,installed.id,'Real WebView must load the active release UI');
  // Observe the real authenticated SSE snapshot; never inject device state into Angular.
  const feed=await page.evaluate(device=>new Promise((resolve,reject)=>{
   const source=new EventSource('/api/v1/devices/events');
   const timeout=setTimeout(()=>{source.close();reject(Error('Authenticated device SSE not ready'));},12000);
   source.addEventListener('agent.status',event=>{
    try{const devices=JSON.parse(event.data);if(devices.some(d=>d.id===device&&d.status==='ONLINE')){
     clearTimeout(timeout);source.close();requestAnimationFrame(()=>requestAnimationFrame(()=>resolve({onlineDevice:device,authenticatedSse:true})));
    }}catch{}
   });
  }),cfg.device);
  fs.writeFileSync(path.join(task,'device-sse-ready.json'),JSON.stringify(feed));
  fs.writeFileSync(path.join(task,'native-ui-ready.json'),JSON.stringify({pid:app.pid,origin,buildId:meta.buildId,realWebView:true,debugLoopbackOnly:true}));
  async function focusNativeInput(){
   await page.evaluate(async()=>{
    const version=await fetch('/_desktop/version');const token=version.headers.get('x-jarvis-desktop-token');if(!token)throw Error('Native handshake unavailable');
    // Existing native Summon action: show/focus NEXA only; no microphone or target-app actions.
    const res=await fetch('/_desktop/window?mode=voice',{method:'POST',headers:{'X-Jarvis-Desktop-Token':token}});if(!res.ok)throw Error('Native summon failed');
   });
   const until=Date.now()+3000;let proof;
   while(Date.now()<until){
    try{proof=JSON.parse(execFileSync('D:/jarvis/.local/nexa-reply-e2e-188-20261221/NexaForegroundProbe.exe',[String(app.pid)],{cwd:'D:/jarvis',windowsHide:true,encoding:'utf8'}));if(proof.matches)break}catch{}
    await new Promise(r=>setTimeout(r,50));
   }
   assert.ok(proof?.matches,'OS foreground must be the actual NEXA process before prompt/Approval input');
   fs.appendFileSync(path.join(task,'native-foreground.ndjson'),JSON.stringify({...proof,at:new Date().toISOString()})+'\n');
  }
  let lastApproval='',lastStop='',submitted=new Set();
  const deadlineE2e=Date.now()+420000;
  while(!fs.existsSync(path.join(task,'native-test-finished'))&&Date.now()<deadlineE2e){
   for(const id of ['click','unicode','replace','image']){
    const file=path.join(task,'command-'+id+'.json');
    if(!submitted.has(id)&&fs.existsSync(file)){
     const command=JSON.parse(fs.readFileSync(file,'utf8'));submitted.add(id);await focusNativeInput();
     if(!await page.locator('.command-input').isVisible())await page.locator('.orb-trigger-btn').evaluate(b=>b.click());
     const response=page.waitForResponse(r=>/\/conversations\/[^/]+\/messages$/.test(new URL(r.url()).pathname)&&r.request().method()==='POST');
     await page.locator('.command-input').fill(command.content);
     await page.locator('.command-input').press('Enter');
     const sent=await response,body=await sent.json(),request=sent.request().postDataJSON();
     assert.equal(sent.status(),202);assert.equal(request.provider,'deepseek');assert.equal(request.executionMode,'DRIVE');assert.equal(request.deviceId,cfg.device);assert.equal(request.content,command.content);
     fs.writeFileSync(path.join(task,'submitted-'+id+'.json'),JSON.stringify({id:body.id,device:request.deviceId,provider:request.provider,mode:request.executionMode,via:'Actual native command input + Enter',at:new Date().toISOString()}));
    }
   }
   const approvalFile=path.join(task,'approval-request.json');
   if(fs.existsSync(approvalFile)){
    const approval=JSON.parse(fs.readFileSync(approvalFile,'utf8'));
    if(approval.id!==lastApproval){
     await focusNativeInput();
     const ack=page.waitForResponse(r=>new URL(r.url()).pathname===`/api/v1/approvals/${approval.id}/approve`&&r.request().method()==='POST');
     const button=page.locator('nexa-skydive-approval-card .btn-approve');
     await button.waitFor();await button.evaluate(b=>b.click());
     const result=await ack;assert.equal(result.status(),200);lastApproval=approval.id;
     fs.appendFileSync(path.join(task,'ui-approvals.ndjson'),JSON.stringify({id:approval.id,at:new Date().toISOString(),via:'Actual native approval button',status:result.status()})+'\n');
    }
   }
   const stopFile=path.join(task,'stop-request.json');
   if(fs.existsSync(stopFile)){
    const stop=JSON.parse(fs.readFileSync(stopFile,'utf8'));
    if(stop.id!==lastStop){
     const ack=page.waitForResponse(r=>new URL(r.url()).pathname===`/api/v1/ai/turns/${stop.id}/cancel`&&r.request().method()==='POST');
     await page.getByRole('button',{name:'Dừng khẩn cấp',exact:true}).evaluate(b=>b.click());
     assert.equal((await ack).status(),200);lastStop=stop.id;
     fs.writeFileSync(path.join(task,'stop-ack.json'),JSON.stringify({id:stop.id}));
    }
   }
   await new Promise(r=>setTimeout(r,35));
  }
 }finally{if(browser){await Promise.allSettled(browser.contexts().flatMap(c=>c.pages()).filter(p=>p.url().startsWith(origin)).map(p=>p.goto(origin+'/build-meta.json',{timeout:2000})));await browser.close().catch(()=>{})}if(app.exitCode===null)app.kill()}
})().catch(e=>{console.error(e.message);process.exitCode=1});
