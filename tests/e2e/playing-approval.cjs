const {chromium}=require('playwright-core'),assert=require('node:assert/strict'),fs=require('node:fs');
(async()=>{
 const browser=await chromium.launch({headless:true,...(process.argv[2]?{executablePath:process.argv[2]}:{channel:'msedge'}),args:['--disable-background-networking']});
 try{
  const page=await browser.newPage();page.setDefaultTimeout(3500);
  await page.route('**/*',r=>{
   const file=new URL(r.request().url()).pathname.slice(1);
   if(!/^[a-z]+\.(html|m?js)$/.test(file))return r.abort();
   return r.fulfill({contentType:file.endsWith('.html')?'text/html; charset=utf-8':'text/javascript',body:fs.readFileSync('scripts/nexa-browser/'+file)});
  });
  await page.addInitScript(()=>{
    window.responses=[];
    window.chrome??={};
    window.chrome.runtime={connect:()=>({
      onMessage:{addListener:f=>window.show=f},onDisconnect:{addListener:()=>{}},
      postMessage:data=>window.responses.push(data)
    })};
  });
  for(const variant of ['choice','deny','single']){
    await page.goto('https://fixture.invalid/panel.html?case='+variant+'#confirm');
    await page.evaluate(single=>window.show({description:'Sample',choices:single?[]:['<img src=x>','Tab 2']}),variant==='single');
    assert.equal(await page.locator('img').count(),0);
    assert.equal(await page.locator('#allow').isVisible(),variant==='single');
    assert.deepEqual(await page.evaluate(()=>window.responses),[]);
    if(variant==='choice')await page.locator('#choices button').nth(1).click();
    else await page.locator(variant==='deny'?'#deny':'#allow').click();
    assert.deepEqual(await page.evaluate(()=>window.responses),[variant==='choice'?{choice:1}:variant==='single']);
  }
  console.log('PASS local picker, no implicit choice, safe title, deny and single confirmation');
 }finally{await browser.close()}
})().catch(e=>{console.error(e.message.slice(0,200));process.exitCode=1});
