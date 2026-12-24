// Local outline only. No page activation or screenshot.
const {chromium}=require(process.env.NEXA_PLAYWRIGHT_CORE||'playwright-core');
const assert=require('node:assert/strict');
const {pathToFileURL}=require('node:url');
const path=require('node:path');
(async()=>{
  const {inspectControls}=await import(pathToFileURL(path.resolve('scripts/nexa-browser/inspect.mjs')).href);
  const browser=await chromium.launch({executablePath:process.argv[2],headless:true,
    args:['--disable-background-networking','--host-resolver-rules=MAP * ~NOTFOUND']});
  try{
    const page=await browser.newPage({viewport:{width:840,height:420}});
    const url='https://fixture.invalid/vision-b';
    await page.route('**/*',r=>r.request().url()===url?r.fulfill({contentType:'text/html',body:'<!doctype html><body></body>'}):r.abort());
    await page.goto(url);
    const failures=[];
    for(const fault of ['session','clip27','left','top','right','bottom','ancestorDisabled','hidden','ad','cover','ambiguous','good']){
      await page.evaluate(f=>{
        const root=document.createElement('div'),btn=document.createElement('button');
        root.style.cssText='position:absolute;left:100px;top:180px;width:240px;height:60px;overflow:hidden';
        btn.style.cssText='position:absolute;left:0;top:0;width:240px;height:60px';
        if(f==='clip27')root.style.left='760px';
        if(['left','right'].includes(f))btn.style.left=(f==='left'?-1:1)+'px';
        if(['top','bottom'].includes(f))btn.style.top=(f==='top'?-1:1)+'px';
        if(f==='ancestorDisabled')root.setAttribute('aria-disabled','true');
        if(f==='ad')root.dataset.ad='1';
        if(f==='hidden')root.setAttribute('aria-hidden','true');
        btn.textContent='GO';
        root.append(btn);
        document.body.replaceChildren(root);
        if(f==='ambiguous'){
          const copy=root.cloneNode(true);copy.style.left='390px';document.body.append(copy);
        }
        if(f==='cover'){
          const mask=document.createElement('div');
          mask.style.cssText='position:absolute;left:218px;top:208px;width:4px;height:4px;background:black';
          document.body.append(mask);
        }
        window.clicks=0;document.onclick=()=>window.clicks++;
      },fault);
      const probe=(index=null,key='',session='A')=>page.evaluate('('+inspectControls.toString()+')(...'+JSON.stringify([url,index,key,session])+')');
      const rows=await probe();
      const r=rows?.[0];
      const marked=r&&await probe(0,JSON.stringify([r.kind,r.name,r.zone,r.next,r.key]),fault==='session'?'B':'A');
      if(Boolean(marked)!==(fault==='good'))failures.push(fault);
      assert.equal(await page.evaluate(()=>window.clicks),0);
    }
    assert.deepEqual(failures,[]);
    console.log('PASS session, clipped 27, four clipped ancestors, disabled, hidden, ad, occlusion, duplicate, valid. Zero clicks.');
  }finally{await browser.close()}
})().catch(e=>{console.error(e.message);process.exitCode=1});
