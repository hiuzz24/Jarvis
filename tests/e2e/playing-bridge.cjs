// Run from the worktree root after Maven offline tests. See playing-bridge.ps1.
const { chromium } = require(process.env.NEXA_PLAYWRIGHT_CORE || 'playwright-core');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { createInterface } = require('node:readline');

async function run() {
  const [browser, executablePath] = process.argv.slice(2);
  assert.ok(['brave','edge'].includes(browser));
  const dir = fs.mkdtempSync(path.join(process.env.TEMP, 'bridge-'));
  const server = process.argv[4] === "--server";
  const approvals = server ? createInterface({input:process.stdin})[Symbol.asyncIterator]() : null;
  const report = server ? console.error : console.log;
  const ext = path.join(dir, 'extension');
  const agent = spawn(path.join(process.env.JAVA_HOME, 'bin/java.exe'),
    ['dev.jarvis.agent.tools.PlayingBridge',browser,...(server ? ['--server'] : [])], {windowsHide:true, stdio:['pipe','pipe','inherit']});
  const lines = createInterface({input:agent.stdout})[Symbol.asyncIterator]();
  const send = value => agent.stdin.write(value+'\n');
  async function read() {
    const timeout = AbortSignal.timeout(20000);
    const line = await Promise.race([lines.next(), new Promise((_,reject) =>
      timeout.onabort = () => reject(Error('Agent timeout')))]);
    assert.ok(!line.done, 'Agent stopped');
    if(server && line.value.startsWith("{")){
      const result = JSON.parse(line.value);
      assert.equal(result.browser,browser);
      process.stdout.write(line.value+"\n");
      return result.state;
    }
    return line.value;
  }
  let ctx;
  try {
    const port = Number(await read());
    assert.ok(port > 0 && port !== 17863);
    fs.cpSync('nexa-browser', ext, {recursive:true});
    for (const name of ['manifest.json','wire.mjs','pair.mjs']) {
      const file = path.join(ext,name);
      fs.writeFileSync(file,fs.readFileSync(file,'utf8').replaceAll('127.0.0.1:17863','127.0.0.1:'+port));
    }
    // Pre-grant the two optional scopes only to this disposable test profile.
    const file = path.join(ext,'manifest.json');
    const manifest = JSON.parse(fs.readFileSync(file));
    assert.deepEqual(manifest.optional_permissions,['tabs']);
    assert.deepEqual(manifest.optional_host_permissions,['https://www.youtube.com/*']);
    manifest.permissions.push(...manifest.optional_permissions.splice(0));
    manifest.host_permissions.push(...manifest.optional_host_permissions.splice(0));
    fs.writeFileSync(file,JSON.stringify(manifest));
    ctx = await chromium.launchPersistentContext('', {executablePath,headless:true,ignoreDefaultArgs:['--mute-audio'],
      args:['--disable-background-networking','--disable-sync','--disable-audio-output',
        '--autoplay-policy=no-user-gesture-required','--host-resolver-rules=MAP * ~NOTFOUND,EXCLUDE 127.0.0.1',
        '--disable-extensions-except='+ext,'--load-extension='+ext]});
    ctx.setDefaultTimeout(6500);
    const worker = ctx.serviceWorkers().find(w=>w.url().endsWith('/worker.js')) ||
      await ctx.waitForEvent('serviceworker',w=>w.url().endsWith('/worker.js'));
    const panel = await ctx.newPage();
    await panel.goto(new URL('panel.html',worker.url()).href);
    await panel.locator('#pair').click();
    assert.equal(await read(),'confirm');
    send(await panel.locator('#code').textContent());
    await panel.getByRole('status').filter({hasText:'Đã kết nối'}).waitFor();
    const tabs = () => panel.evaluate(()=>chrome.tabs.query({windowType:'normal'}).then(rows=>
      rows.map(t=>({title:t.title,active:t.active,pinned:t.pinned,muted:t.mutedInfo.muted}))));
    async function active(name) {
      assert.deepEqual((await tabs()).filter(t=>t.active).map(t=>t.title),[name]);
    }
    async function fixture(name, url) {
      const page = await ctx.newPage();
      await page.route('**/*',r=>r.request().url()===url ? r.fulfill({contentType:'text/html',
        body:'<title>'+name+'</title><div id="movie_player"><video class="html5-main-video" width="320" height="200" muted loop></video></div>'}) : r.abort());
      await page.goto(url);
      return page;
    }
    async function until(predicate,arg) {
      const end = Date.now()+6000;
      while(!await panel.evaluate(predicate,arg)){
        if(Date.now()>end) throw Error('Tab condition timed out: '+predicate);
        await new Promise(resolve=>setTimeout(resolve,50));
      }
    }
    async function sound(page,count) {
      await page.evaluate(async()=>{
        const audio = window.audio = new AudioContext();
        const tone = audio.createOscillator(), gain = audio.createGain();
        gain.gain.value = 0.05;
        tone.connect(gain).connect(audio.destination);
        tone.start();
        await audio.resume();
      });
      await until(async n=>(await chrome.tabs.query({audible:true})).length===n,count);
    }
    async function ask(action) {
      if(server){
        process.stdout.write("ASK "+action+"\n");
        assert.equal((await approvals.next()).value,action);
      }
      const next = ctx.waitForEvent('page');
      send(action);
      const popup = await next.catch(async e=>{ report(action,await read());throw e; });
      await popup.locator('#confirm').waitFor();
      assert.ok(popup.url().startsWith(panel.url()+'#'));
      return popup;
    }
    async function decide(action,button='allow',expected='verified') {
      const popup = await ask(action);
      await popup.locator('#'+button).click();
      assert.equal(await read(),expected,action);
    }
    const alpha = await fixture('Alpha','https://www.youtube.com/watch?v=aaaaaaaaaaa');
    const home = await fixture('Home','https://fixture.invalid/home');
    send('focus_playing');
    assert.equal(await read(),'TAB_NOT_FOUND');
    await active('Home');
    report('PASS empty');
    await alpha.bringToFront();
    await sound(alpha,1);
    await home.bringToFront();
    if(!server){
    await decide('focus_playing','deny','ACCESS_DENIED');
    await active('Home');
    const stale = await ask('focus_playing');
    await alpha.evaluate(()=>document.title='Changed');
    await until(async()=> (await chrome.tabs.query({title:'Changed'})).length===1);
    await stale.locator('#allow').click();
    assert.equal(await read(),'TARGET_CLOSED');
    await active('Home');
    await alpha.evaluate(()=>document.title='Alpha');
    await until(async()=> (await chrome.tabs.query({title:'Alpha'})).length===1);
    report('PASS deny, stale');
    }
    for (const action of ['focus_playing','focus']) {
      await home.bringToFront();
      await decide(action);
      await active('Alpha');
      report('PASS',action);
    }
    for (const action of ['pin','unpin','mute','unmute']) {
      await decide(action);
      assert.equal((await tabs()).find(t=>t.title==='Alpha')[action.endsWith('pin')?'pinned':'muted'],!action.startsWith('un'));
      report('PASS',action);
    }
    const beta = await fixture('Beta','https://fixture.invalid/beta');
    await sound(beta,2);
    await home.bringToFront();
    const picker = await ask('focus_playing');
    await picker.locator('#choices button').first().waitFor();
    assert.equal(await picker.locator('#choices button').count(),2);
    assert.equal(await picker.locator('#allow').isVisible(),false);
    await active('Home');
    await picker.getByRole('button',{name:/Beta/}).click();
    assert.equal(await read(),'verified');
    await active('Beta');
    await decide('focus_playing_youtube');
    await active('Alpha');
    report('PASS choose, YouTube filter');
    // Generate a deterministic local clip via Edge, since Brave may block canvas capture.
    const producer = await chromium.launch({channel:'msedge',headless:true,args:['--disable-background-networking']});
    let bytes;
    try {
      const blank = await producer.newPage();
      bytes = await blank.evaluate(async()=>{
        const canvas=document.createElement('canvas'), context=canvas.getContext('2d');
        document.body.append(canvas);
        const stream=canvas.captureStream(15), chunks=[];
        const track=stream.getVideoTracks()[0];
        const recorder=new MediaRecorder(stream,{mimeType:'video/webm;codecs=vp8'});
        recorder.ondataavailable=e=>chunks.push(e.data);
        const done=new Promise(resolve=>recorder.onstop=resolve);
        recorder.start(250);
        for(let i=0;i<180;i++){
          context.fillStyle=i%2?'teal':'navy';
          context.fillRect(0,0,300,150);
          track.requestFrame();
          await new Promise(resolve=>setTimeout(resolve,40));
          if(i>=40 && chunks.some(c=>c.size>512)) break;
        }
        recorder.stop();
        await done;
        stream.getTracks().forEach(t=>t.stop());
        return Array.from(new Uint8Array(await new Blob(chunks).arrayBuffer()));
      });
      assert.ok(bytes.length>512, 'Expected encoded frames, not a WebM header');
    } finally { await producer.close(); }
    await alpha.evaluate(async bytes=>{
      const v=document.querySelector('video');
      v.src=URL.createObjectURL(new Blob([Uint8Array.from(bytes)],{type:'video/webm'}));
      await v.play();
    },bytes);
    await alpha.waitForFunction(()=>document.querySelector('video').currentTime>0);
    await home.bringToFront();
    for (const action of ['pause','resume']) {
      await decide(action);
      assert.equal(await alpha.evaluate(()=>document.querySelector('video').paused),action==='pause');
      await active('Home');
      report('PASS background', action);
    }
    for (const [action,key,value] of [
      ['speed_up','playbackRate',1.25], ['speed_down','playbackRate',1],
      ['quieter','volume',0.9], ['louder','volume',1]
    ]) {
      await decide(action);
      assert.equal(await alpha.evaluate(k=>document.querySelector('video')[k],key),value);
      await active('Home');
      report('PASS background',action);
    }
    if(server) return;
    const revoked = await ask('focus');
    send('revoke');
    assert.equal(await read(),'CANCELLED');
    await Promise.all([revoked.waitForEvent('close'),revoked.locator('#allow').click()]);
    await active('Home');
    report('PASS revoked permit');
    // Hold the next encrypted ready request after local Allow. Never inspect its body.
    const afterAllow = await ask('focus');
    let cancellation;
    const endpoint = 'http://127.0.0.1:'+port+'/v1/'+browser;
    await ctx.route(endpoint,async route=>{
      if(route.request().method() !== 'POST') return route.continue();
      send('revoke');
      cancellation = await read();
      await route.continue();
    }, {times:1});
    await Promise.all([afterAllow.waitForEvent('close'),afterAllow.locator('#allow').click()]);
    assert.equal(cancellation,'CANCELLED','Approval barrier');
    await active('Home');
    report('PASS permit revoked after Allow');
    const pending = await ask('focus');
    const closed = pending.waitForEvent('close');
    await panel.locator('#pause').click();
    await closed;
    assert.equal(await read(),'DEADLINE_EXCEEDED');
    await active('Home');
    report('PASS disconnected');
  } finally {
    if(server) process.stdin.destroy();
    agent.stdin.end();
    agent.kill();
    if(ctx) await ctx.close();
  }
}
run().catch(error=>{console.error(error);process.exitCode=1;});
