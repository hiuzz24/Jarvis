// node tests/e2e/personal-follow-up.cjs <browser-executable> <edge|brave> from repository root. Isolated Chromium profile, intercepted pages and synthetic PCM only.
const {chromium}=require('playwright-core');
const assert=require('node:assert/strict');
const fs=require('node:fs'), path=require('node:path');
const yt='https://www.youtube.com';
const ids=['aaaaaaaaaaa','bbbbbbbbbbb','ccccccccccc'];
const search='<ytd-search>'+ids.map((id,i)=>
  '<ytd-video-renderer><a id="video-title" href="/watch?v='+id+'">Episode '+(3-i)+'</a></ytd-video-renderer>').join('')+'</ytd-search>';
// Seekable 120 s silent WAV in a real HTMLMediaElement, no codec or network dependency.
const player=`<title>Fixture</title><div id="movie_player">
<video class="html5-main-video" width="320" height="180" muted></video>
<button class="ytp-subtitles-button" aria-pressed="false" onclick="this.setAttribute('aria-pressed','true')">CC</button></div>
<script>
const v=document.querySelector('video'), n=8000*120, bytes=new Uint8Array(44+n);
const data=new DataView(bytes.buffer);
for(const [off,tag] of [[0,'RIFF'],[8,'WAVEfmt '],[36,'data']])bytes.set(new TextEncoder().encode(tag),off);
for(const [off,value] of [[4,n+36],[16,16],[24,8000],[28,8000],[40,n]])data.setUint32(off,value,true);
for(const [off,value] of [[20,1],[22,1],[32,1],[34,8]])data.setUint16(off,value,true);
bytes.fill(128,44);
v.src=URL.createObjectURL(new Blob([bytes],{type:'audio/wav'})); v.play();
</script>`;
async function main(){
  const ext=fs.mkdtempSync(path.join(process.env.TEMP,'follow-ext-'));
  fs.cpSync('nexa-browser',ext,{recursive:true});
  const manifest=JSON.parse(fs.readFileSync(path.join(ext,'manifest.json')));
  manifest.permissions.push(...manifest.optional_permissions.splice(0));
  manifest.host_permissions.push(...manifest.optional_host_permissions.splice(0));
  // No bridge to a running Agent. Only the controller modules are needed.
  fs.writeFileSync(path.join(ext,'worker.js'),'chrome.runtime.onInstalled.addListener(()=>{});');
  fs.writeFileSync(path.join(ext,'manifest.json'),JSON.stringify(manifest));
  fs.writeFileSync(path.join(ext,'fixture.html'),'<script type="module" src="fixture.js"></script>');
  fs.writeFileSync(path.join(ext,'fixture.js'),`
    import {controller} from './tabs.mjs';
    let chosen;
    // Intercept the initial navigation too. A tabs.create URL may load before Playwright attaches.
    const tabs=Object.create(chrome.tabs);
    tabs.create=async options=>{
      const tab=await chrome.tabs.create({...options,url:'about:blank'});
      await window.navigateFixture(options.url);
      return chrome.tabs.get(tab.id);
    };
    const prepare=controller({tabs,permissions:chrome.permissions,scripting:chrome.scripting},()=>chosen);
    window.run=async ([action,query,family])=>{
      [chosen]=await chrome.tabs.query({active:true,currentWindow:true});
      const job=await prepare({action,query},family);
      return (await job.run(Date.now()+8000)).state;
    };
  `);
  const ctx=await chromium.launchPersistentContext('',{executablePath:process.argv[2],headless:true,
    args:['--disable-sync','--disable-background-networking','--autoplay-policy=no-user-gesture-required',
      '--host-resolver-rules=MAP * ~NOTFOUND','--disable-extensions-except='+ext,'--load-extension='+ext]});
  try{
    ctx.setDefaultTimeout(6000);
    await ctx.route('**/*',r=>{
      const u=new URL(r.request().url());
      if(u.protocol==='chrome-extension:')return r.continue();
      if(u.origin!==yt || !['/watch','/results'].includes(u.pathname))return r.abort();
      return r.fulfill({contentType:'text/html',body:u.pathname==='/results'?search:player});
    });
    const panel=ctx.pages()[0];
    const worker=ctx.serviceWorkers().find(w=>w.url().endsWith('/worker.js')) ||
      await ctx.waitForEvent('serviceworker',w=>w.url().endsWith('/worker.js'));
    panel.on('pageerror',e=>console.error(e.message));
    await panel.goto(new URL('fixture.html',worker.url()).href);
    await panel.waitForFunction(()=>!!window.run);
    await panel.exposeFunction('navigateFixture',async url=>{
      assert.ok(ids.some(id=>url===yt+'/watch?v='+id));
      const page=ctx.pages().findLast(p=>p.url()==='about:blank')||await ctx.waitForEvent('page');
      await page.goto(url);
    });
    const list=await ctx.newPage();
    await list.goto(yt+'/results?search_query=demo');
    const run=(action,query='')=>panel.evaluate(args=>window.run(args),[action,query,process.argv[3]]);
    let tab;
    for(const index of [1,3]){
      const [opened,state]=await Promise.all([ctx.waitForEvent('page'),run('result_index',String(index))]);
      assert.equal(state,'verified');
      tab=opened;
      assert.equal(tab.url(),yt+'/watch?v='+ids[index-1]);
      assert.ok(await tab.evaluate(()=>!v.paused&&v.currentTime>0));
      console.log('PASS',index===1?'search_first':'third_result');
    }
    await tab.evaluate(()=>v.pause());
    for(const [action,label,delta] of [['seek_forward_30','seek_forward_30',30],
        ['seek_forward_30','seek_again',30],['seek_back_30','seek_back_30',-30]]){
      const start=await tab.evaluate(()=>v.currentTime);
      assert.equal(await run(action),'verified');
      assert.ok(Math.abs(await tab.evaluate(()=>v.currentTime)-start-delta)<.15);
      console.log('PASS',label);
    }
    const count=ctx.pages().length;
    assert.equal(await run('resume'),'verified');
    assert.equal(ctx.pages().length,count);
    assert.ok(await tab.evaluate(()=>!v.paused));
    console.log('PASS resume_recent');
    assert.equal(await run('captions'),'verified');
    assert.equal(await tab.locator('button').getAttribute('aria-pressed'),'true');
    console.log('PASS captions');
    // Playwright evaluate can supply transient user activation. Test both conditions.
    await tab.bringToFront();
    await tab.waitForFunction(()=>!navigator.userActivation.isActive,null,{timeout:10000});
    const cold=await run('fullscreen');
    if(cold==='verified'){
      assert.ok(await tab.evaluate(()=>document.fullscreenElement===document.querySelector('#movie_player')));
      await tab.evaluate(()=>document.exitFullscreen());
      console.log('fullscreen without activation verified');
    }else{
      assert.equal(cold,'unavailable');
      assert.ok(await tab.evaluate(()=>!document.fullscreenElement));
      console.log('STOP fullscreen without activation');
    }
    await tab.locator('video').click();
    assert.equal(await run('fullscreen'),'verified');
    assert.ok(await tab.evaluate(()=>document.fullscreenElement===document.querySelector('#movie_player')));
    console.log('PASS fullscreen after interaction');
    await tab.evaluate(()=>document.exitFullscreen());
    const url=tab.url();
    await tab.evaluate(()=>document.title='UniqueClip');
    await run('close','UniqueClip');
    const [restored,state]=await Promise.all([ctx.waitForEvent('page'),run('restore_last')]);
    assert.equal(state,'sent');
    await restored.waitForURL(url);
    await assert.rejects(run('restore_last'),/missing/);
    console.log('PASS restore_last');
  }finally{await ctx.close()}
}
main().catch(e=>{console.error(e);process.exitCode=1});
