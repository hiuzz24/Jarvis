const fs=require('fs'),path=require('path'),assert=require('assert/strict'),{spawn}=require('child_process'),{createHash}=require('crypto');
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
  fs.writeFileSync(path.join(task,'native-ui-ready.json'),JSON.stringify({pid:app.pid,origin,buildId:meta.buildId,realWebView:true,debugLoopbackOnly:true}));
  const ready=Date.now()+45000;while(!fs.existsSync(path.join(task,'click-stop.request'))&&Date.now()<ready){if(app.exitCode!==null)throw Error('Native exited before Stop');await new Promise(r=>setTimeout(r,2))}
  assert.ok(fs.existsSync(path.join(task,'click-stop.request')),'Typing trigger required');
  const response=page.waitForResponse(r=>new URL(r.url()).pathname===`/api/v1/ai/turns/${cfg.run}/cancel`&&r.request().method()==='POST',{timeout:8000});
  // Activate the production button/Angular handler in its actual native WebView; no desktop mouse injection.
  const clickedAt=new Date().toISOString();await page.getByRole('button',{name:'Dừng khẩn cấp',exact:true}).evaluate(button=>button.click());
  const ack=await response;assert.equal(ack.status(),200);
  fs.writeFileSync(path.join(task,'native-button-result.json'),JSON.stringify({status:'PASS',realWebView:true,nativePid:app.pid,buildId:meta.buildId,button:'Dừng khẩn cấp',activation:'DOM click on actual native WebView button',cancelHttp:ack.status(),run:cfg.run,clickedAt,computerUse:false,physicalPointerHitTestCovered:false},null,2));
  const finish=Date.now()+15000;while(!fs.existsSync(path.join(task,'native-test-finished'))&&Date.now()<finish)await new Promise(r=>setTimeout(r,50));
 }finally{if(browser){await Promise.allSettled(browser.contexts().flatMap(c=>c.pages()).filter(p=>p.url().startsWith(origin)).map(p=>p.goto(origin+'/build-meta.json',{timeout:2000})));await browser.close().catch(()=>{})}if(app.exitCode===null)app.kill()}
})().catch(e=>{console.error(e.message);process.exitCode=1});
