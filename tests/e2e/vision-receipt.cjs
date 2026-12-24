// Only a synthetic document. The action under test is the extension's local outline.
const {chromium}=require(process.env.NEXA_PLAYWRIGHT_CORE||'playwright-core');
const path=require('node:path');
const assert=require('node:assert/strict');
const {pathToFileURL}=require('node:url');

(async()=>{
  const {inspectControls}=await import(pathToFileURL(path.resolve('scripts/nexa-browser/inspect.mjs')).href);
  const browser=await chromium.launch({executablePath:process.argv[2],headless:true,
    args:['--disable-background-networking','--host-resolver-rules=MAP * ~NOTFOUND']});
  try {
    const url='https://fixture.invalid/receipt';
    const page=await browser.newPage({viewport:{width:840,height:420}});
    await page.route('**/*',route=>route.request().url()===url?
      route.fulfill({contentType:'text/html',body:'<!doctype html><body></body>'}):route.abort());
    await page.goto(url);
    const probe=(i=null,key='')=>page.evaluate('('+inspectControls.toString()+')(...'+JSON.stringify([url,i,key])+')');
    const controls=['button','a','select','input','video','div'];
    async function prepare(tag,left,top,fault){
      await page.evaluate(({tag,left,top,fault})=>{
        const target=document.createElement(tag),other=document.createElement('button');
        target.id='target';other.id='other';
        if(tag==='input')target.type='search';
        if(tag==='a')target.href='/fixture';
        if(tag==='div')target.setAttribute('role','button');
        target.setAttribute('aria-label','Test control');
        target.style.cssText='position:fixed;box-sizing:border-box;width:120px;height:44px;background:blue;left:'+left+'px;top:'+top+'px';
        other.style.cssText='position:fixed;left:410px;top:205px';
        document.body.replaceChildren(target,other);
        window.attempts=0;window.clicks=0;
        document.onclick=()=>window.clicks++;
        target.animate=(...args)=>{
          window.attempts++;
          const animation=Element.prototype.animate.apply(fault==='wrong'?other:target,args);
          if(fault==='cancel')animation.cancel();
          if(fault==='paused')animation.pause();
          if(fault==='detached')target.replaceWith(target.cloneNode(true));
          if(fault==='disabled')target.disabled=true;
          if(fault==='moved')target.style.left='35px';
          if(fault==='renamed')target.setAttribute('aria-label','Different');
          if(fault==='cover')document.body.insertAdjacentHTML('beforeend','<div style="position:fixed;inset:0;z-index:5"></div>');
          return animation;
        };
      },{tag,left,top,fault});
      const [row]=await probe();
      return JSON.stringify([row.kind,row.name,row.zone,row.next,row.key]);
    }
    const read=()=>page.evaluate(()=>({
      target:document.getElementById('target').getAnimations().filter(a=>a.playState==='running').length,
      other:document.getElementById('other').getAnimations().length,attempts:window.attempts,clicks:window.clicks
    }));
    for(const [x,y] of [[-1,90],[721,90],[90,-1],[90,377]]){
      const signature=await prepare('button',x,y);
      assert.equal(await probe(0,signature),null,'clipped '+x+','+y);
      assert.equal((await read()).attempts,0);
    }
    for(const fault of ['wrong','cancel','paused','detached','disabled','moved','renamed','cover']){
      const signature=await prepare('button',30,60,fault);
      assert.equal(await probe(0,signature),null,fault);
      assert.equal(await probe(0,signature),null,'replay');
      const actual=await read();
      assert.equal(actual.attempts,1);
      assert.equal(actual.clicks,0);
      assert.equal(actual.other,0);
    }
    console.log('PASS rejected 4 clipped edges and 8 invalid effects, no retry');
    let verified=0;
    for(const tag of controls){
      for(const [x,y] of [[1,1],[360,1],[719,1],[1,188],[719,188],[1,375],[360,375],[719,375]]){
        const signature=await prepare(tag,x,y);
        assert.equal(await probe(0,signature),true,tag+' '+x+','+y);
        assert.equal(await probe(0,signature),null);
        assert.deepEqual(await read(),{target:1,other:0,attempts:1,clicks:0});
        verified++;
      }
    }
    console.log('PASS verified outlines',verified,'/48, no page clicks');
  } finally {await browser.close();}
})().catch(e=>{console.error(e.message);process.exitCode=1});
