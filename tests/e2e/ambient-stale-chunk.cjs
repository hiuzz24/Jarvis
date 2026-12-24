const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {chromium}=require('playwright-core');
const root=path.resolve('jarvis-web/dist/jarvis-web/browser'), base='http://127.0.0.1:8080';
const csp="default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; media-src 'self' blob:; object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'";
(async()=>{
 const browser=await chromium.launch({executablePath:'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:true});
 try{
  for(const persistent of [false,true]){
   const page=await browser.newPage({viewport:{width:384,height:154}});
   let documents=0,blocked=0;
   await page.route('**/*',route=>{
    const req=route.request(),u=new URL(req.url());
    if(u.origin!==base)return route.abort();
    if(u.pathname==='/_desktop/version')return route.fulfill({json:{buildId:'fixture'},headers:{'x-jarvis-desktop-shell':'1','x-jarvis-ambient-visible':'1'}});
    if(u.pathname.startsWith('/_desktop/'))return route.fulfill({json:{}});
    if(u.pathname.startsWith('/api/'))return route.fulfill({json:u.pathname==='/api/v1/auth/me'?{id:'00000000-0000-0000-0000-000000000001',username:'fixture'}:[]});
    if(req.isNavigationRequest()){
      documents++;
      return route.fulfill({path:path.join(root,'index.html'),contentType:'text/html',headers:{'content-security-policy':csp}});
    }
    const file=path.join(root,u.pathname);
    if(!fs.existsSync(file))return route.fulfill({status:404,body:''});
    if(u.pathname.endsWith('.js')&&(persistent||documents===1)&&fs.readFileSync(file,'utf8').includes('nexa-ambient-shell')){
      blocked++;
      return route.fulfill({path:path.join(root,'index.html'),contentType:'text/html'});
    }
    return route.fulfill({path:file,contentType:u.pathname.endsWith('.js')?'text/javascript':undefined});
   });
   await page.goto(base+'/ambient');
   if(persistent){
    await page.locator('#ambient-startup-retry').waitFor({state:'visible',timeout:16000});
    await page.waitForTimeout(1000);
   }else{
    await page.locator('.ambient-stage').waitFor({state:'visible',timeout:15000});
    assert.equal(await page.locator('#ambient-startup-fallback').isVisible(),false);
   }
   assert.ok(blocked>0);
   assert.equal(documents,2);
   console.log(persistent?'PERSISTENT_FAILURE_SHOWS_RETRY_WITHOUT_LOOP':'STALE_CHUNK_RECOVERS_ON_FRESH_NAVIGATION');
   await page.close();
  }
 }finally{await browser.close();}
})().catch(e=>{console.error(e.message);process.exitCode=1;});
