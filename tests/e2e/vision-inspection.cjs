// Run from repository root with the browser executable as argv[2]. No Owner profile or network.
const {chromium}=require(process.env.NEXA_PLAYWRIGHT_CORE||'playwright-core');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');

(async()=>{
  const ext=fs.mkdtempSync(path.join(process.env.TEMP,'vision-inspect-'));
  fs.cpSync('nexa-browser',ext,{recursive:true});
  const file=path.join(ext,'manifest.json');
  const manifest=JSON.parse(fs.readFileSync(file));
  manifest.host_permissions=['https://fixture.invalid/*'];
  fs.writeFileSync(file,JSON.stringify(manifest));
  const context=await chromium.launchPersistentContext('',{headless:true,executablePath:process.argv[2],
    args:['--disable-background-networking','--disable-sync','--host-resolver-rules=MAP * ~NOTFOUND',
      '--disable-extensions-except='+ext,'--load-extension='+ext]});
  try{
    context.setDefaultTimeout(6000);
    const worker=context.serviceWorkers().find(w=>w.url().endsWith('/worker.js'))||
      await context.waitForEvent('serviceworker',w=>w.url().endsWith('/worker.js'));
    const panel=await context.newPage();
    await panel.goto(new URL('panel.html',worker.url()).href);
    const page=await context.newPage();
    const url='https://fixture.invalid/test';
    await page.route('**/*',r=>r.request().url()===url?r.fulfill({contentType:'text/html',body:
      '<style>button{position:fixed;left:65%;top:70%;width:20%;height:18%;background:blue}</style>'+
      '<button onclick="window.pressed=true">Play</button><div data-ad><button style="left:0">Ad</button></div>'}):r.abort());
    await page.goto(url);
    const bind=()=>panel.evaluate(async url=>{
      const [tab]=await chrome.tabs.query({url,active:true});
      const [frame]=await chrome.scripting.executeScript({target:{tabId:tab.id,frameIds:[0]},func:()=>true});
      const digest=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(url)))).join('.');
      const chosen={id:tab.id,windowId:tab.windowId,session:crypto.randomUUID(),documentId:frame.documentId,digest};
      await chrome.storage.session.set({chosen});
      return chosen;
    },url);
    const scan=(chosen,row)=>panel.evaluate(async ([target,entry])=>{
      const {scanSelected}=await import('./inspect.mjs');
      return entry?scanSelected(chrome,target,0,JSON.stringify([entry.kind,entry.name,entry.zone,entry.next,entry.key])):
        scanSelected(chrome,target);
    },[chosen,row]);
    const prior=await bind();
    const [priorRow]=await scan(prior);
    const chosen=await bind();
    assert.equal(chosen.documentId,prior.documentId);
    assert.notEqual(chosen.session,prior.session);
    assert.equal(await scan(chosen,priorRow),null,"previous outline cannot cross shares on the same document");
    await panel.reload();
    await panel.locator('summary').first().click();
    await panel.locator('#scan').click();
    const targetRow=panel.locator('#controls button').first();
    await targetRow.click();
    const mark=panel.locator('#markTarget');
    await mark.waitFor({timeout:1500});
    const position=await panel.locator('#targetRect').evaluate(el=>[el.style.left,el.style.top].map(parseFloat));
    assert.ok(Math.abs(position[0]-65)<0.1 && Math.abs(position[1]-70)<0.1);
    await panel.locator('#cancelTarget').click();
    assert.equal(await mark.isVisible(),false);
    await targetRow.click();
    await mark.click();
    await panel.locator('#inspectionResult').filter({hasText:'Đã đánh dấu'}).waitFor();
    assert.equal(await mark.isVisible(),false);
    assert.ok(!await page.evaluate(()=>window.pressed));
    console.log('PASS local map, cancel and mark once without activating target');
    const rows=await scan(chosen);
    assert.equal(rows.length,1);
    assert.equal(rows[0].zone,9);
    await page.evaluate(()=>document.querySelector('button').style.left='69%');
    assert.equal(await scan(chosen,rows[0]),null,'same cell but moved since preview');
    await page.evaluate(()=>document.querySelector('button').style.left='65%');
    assert.equal(await scan(chosen,rows[0]),null,'a rejected check consumes the preview');
    const [stable]=await scan(chosen);
    assert.equal(await scan(chosen,stable),true);
    assert.equal(await scan(chosen,stable),null,'no repeat');
    for(const change of ['role','disabled','zoom','width','label','covered']){
      const [row]=await scan(chosen);
      await page.evaluate(kind=>{
        const b=document.querySelector('button');
        if(kind==='role')b.setAttribute('role','switch');
        if(kind==='disabled')b.disabled=true;
        if(kind==='zoom')document.body.style.zoom='1.1';
        if(kind==='width')b.style.width='18%';
        if(kind==='label')b.textContent='Different';
        if(kind==='covered')document.body.insertAdjacentHTML('beforeend','<div id="layer" style="position:fixed;inset:0;z-index:9"></div>');
      },change);
      assert.equal(await scan(chosen,row),null,change);
      await page.evaluate(()=>{
        document.getElementById('layer')?.remove();
        document.body.style.zoom='';
        const b=document.querySelector('button');
        b.removeAttribute('role');b.disabled=false;b.style.width='';b.textContent='Play';
      });
    }
    assert.ok(!await page.evaluate(()=>window.pressed));
    const [target]=await scan(chosen);
    await page.evaluate(()=>document.body.insertAdjacentHTML('beforeend','<div style="position:fixed;inset:0;background:black;z-index:99"></div>'));
    assert.equal(await scan(chosen,target),null,'overlay must block highlight');
    await page.reload();
    assert.equal(await scan(chosen),null,'same URL, different document');
    const fresh=await bind();
    assert.equal((await scan(fresh)).length,1);
    await bind();
    assert.equal(await scan(fresh),null,'same document, new selection');
    assert.ok(!await page.evaluate(()=>window.pressed));
    console.log('PASS scoped document, occlusion, same-URL reload, new share, zone 9 and ad exclusion');
  }finally{await context.close();}
})().catch(e=>{console.error(e.message);process.exitCode=1});
