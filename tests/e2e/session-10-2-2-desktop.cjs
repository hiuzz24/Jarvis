const assert = require('node:assert/strict');
const { chromium } = require('playwright-core');
const { spawn } = require('node:child_process');
const { randomUUID } = require('node:crypto');
const { mkdirSync, writeFileSync } = require('node:fs');
const path = require('node:path');
const { createWindowsHarness, stop, until, finish } = require('./windows-harness.cjs');

const executable = process.env.NEXA_INSTALLED_EXE;
const debugPort = 19249;
const desktopOrigin = 'http://127.0.0.1:8080';
process.env.JARVIS_E2E_DESKTOP = 'true';
const h = createWindowsHarness('contextdesktop','NEXA-DESKTOP-QA');

async function main() {
  let server, app, cdp;
  try {
    assert.ok(executable);
    for (const port of [8080,debugPort]) {
      const occupied = await fetch('http://127.0.0.1:'+port,{signal:AbortSignal.timeout(750)}).then(()=>true).catch(()=>false);
      assert.equal(occupied,false,'A desktop or debugger is already running');
    }
    server = h.startServer(1);
    await h.waitHttp(h.base+'/api/v1/health',server);
    const isolated = path.join(h.testRun,'desktop-root');
    const scripts = path.join(isolated,'scripts');
    mkdirSync(scripts,{recursive:true});
    // The installed app calls its normal launcher entry. In this run the backend is already up.
    writeFileSync(path.join(scripts,'start-dev.ps1'), "param([switch]$Desktop,[switch]$NoBrowser)\r\n"+
      "if ((Invoke-RestMethod '"+h.base+"/api/v1/health' -TimeoutSec 3).status -ne 'UP') { exit 1 }\r\nexit 0");
    app = spawn(executable,[],{
      cwd:isolated,windowsHide:true,stdio:'ignore',
      env:{...process.env,JARVIS_DESKTOP_ROOT:isolated,JARVIS_DESKTOP_API_PORT:new URL(h.base).port,
        WEBVIEW2_USER_DATA_FOLDER:path.join(h.testRun,'webview-profile'),
        WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS:'--remote-debugging-port='+debugPort}
    });
    await until(async () => (await fetch('http://127.0.0.1:'+debugPort+'/json/version').catch(()=>null))?.ok,
      'installed WebView2 debug endpoint',25000);
    cdp=await chromium.connectOverCDP('http://127.0.0.1:'+debugPort);
    const ctx=cdp.contexts()[0];
    await until(()=>ctx.pages().some(page=>page.url().startsWith(desktopOrigin)),
      'desktop shell navigation',12000);
    const page=ctx.pages().find(page=>page.url().startsWith(desktopOrigin));
    const api=ctx.request;
    await until(async()=> (await api.get(desktopOrigin+'/api/v1/health')).status()===200,
      'desktop gateway health through isolated server',16000);
    const health=await api.get(desktopOrigin+'/api/v1/health');
    assert.equal(health.status(),200);
    assert.equal((await health.json()).status,'UP');
    const credentials={username:'desktop-qa',password:randomUUID()};
    const csrf=await (await api.get(h.base+'/api/v1/auth/csrf')).json();
    const setup=await api.post(h.base+'/api/v1/setup/owner',{
      data:credentials,headers:{[csrf.headerName]:csrf.token,Origin:h.base}
    });
    assert.equal(setup.status(),201);
    await page.goto(desktopOrigin+'/login');
    await page.locator('input[autocomplete="username"]').fill(credentials.username,{timeout:7000});
    await page.locator('input[autocomplete="current-password"]').fill(credentials.password);
    await page.locator('button[type="submit"]').click();
    await page.waitForURL(url=>url.pathname!='/login',{timeout:10000});
    const who=await api.get(desktopOrigin+'/api/v1/auth/me');
    assert.equal(who.status(),200);
    await page.goto(desktopOrigin+'/chat');
    await page.locator('jarvis-chat').waitFor({timeout:10000});
    console.log('INSTALLED_DESKTOP_WEBVIEW_LOGIN_CHAT_PASS');
  } finally {
    if(cdp) await cdp.close().catch(()=>{});
    await stop(app);
    await stop(server);
    console.log('TEST_LOGS '+h.testRun);
  }
}
main().then(()=>finish(0)).catch(error=>{console.error(error);finish(1)});
