// Offline browser regression: synthetic credentials only; all URLs intercepted.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {chromium}=require('playwright-core');
const root=path.resolve(process.env.NEXA_AUTH_TEST_ASSETS||'jarvis-web/dist/jarvis-web/browser');
const base='http://127.0.0.1:49173';
const output=process.env.NEXA_AUTH_TEST_OUTPUT;
const user='fixture-owner',password='Fixture-Only-Passphrase-42';
(async()=>{
 const browser=await chromium.launch({executablePath:'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:true});
 let external=0;
 try{
  for(const mode of ['typed','silent-both','silent-password','enter-submit','blank-after-fill','invalid-length','retry','setup-silent','setup-invalid']){
   const page=await browser.newPage();let calls=0,csrf=0;const errors=[];
   page.on('pageerror',e=>errors.push(e.message));
   const setup=mode.startsWith('setup-');
   await page.route('**/*',async route=>{
    const req=route.request(),u=new URL(req.url());
    if(u.origin!==base){external++;return route.abort();}
    if(u.pathname==='/api/v1/setup/status')return route.fulfill({json:{configured:!setup}});
    if(u.pathname==='/api/v1/auth/me')return route.fulfill({status:401,json:{}});
    if(u.pathname==='/api/v1/auth/csrf'){csrf++;return route.fulfill({json:{headerName:'X-CSRF-Token',token:'fixture-csrf'}});}
    if(['/api/v1/auth/login','/api/v1/setup/owner'].includes(u.pathname)){
     calls++;assert.equal(req.method(),'POST');assert.equal(req.headers()['x-csrf-token'],'fixture-csrf');
     const body=req.postDataJSON();assert.equal(body.username,user);assert.equal(body.password,password);
     return route.fulfill({status:401,json:{}}); // Controlled server rejection; no real account, no session.
    }
    if(u.pathname.startsWith('/api/')||u.pathname.startsWith('/_desktop/'))return route.fulfill({json:[]});
    if(req.isNavigationRequest())return route.fulfill({path:path.join(root,'index.html'),contentType:'text/html'});
    const file=path.resolve(root,'.'+u.pathname);if(!file.startsWith(root+path.sep)||!fs.existsSync(file))return route.fulfill({status:404,body:''});
    return route.fulfill({path:file,contentType:({'.js':'text/javascript','.css':'text/css','.json':'application/json','.svg':'image/svg+xml','.woff2':'font/woff2'})[path.extname(file)]||'application/octet-stream'});
   });
   await page.goto(base+(setup?'/setup':'/login'));await page.locator('#password').waitFor();
   const silent=async(values)=>page.evaluate(values=>{for(const [key,value] of Object.entries(values))document.getElementById(key).value=value;},values);
   if(mode==='typed'||mode==='blank-after-fill'||mode==='retry'){
    await page.locator('#username').fill(user);await page.locator('#password').fill(password);
    if(mode==='blank-after-fill')await silent({password:''});
   }else if(mode==='silent-password'){
    await page.locator('#username').fill(user);await silent({password});
   }else await silent({username:user,password:mode==='invalid-length'?'x'.repeat(73):mode==='setup-invalid'?'short':password});
   if(mode==='enter-submit')await page.locator('#password').press('Enter');else await page.locator('button[type=submit]').click();
   await page.getByRole('alert').waitFor();
   const localReject=['blank-after-fill','invalid-length','setup-invalid'].includes(mode);
   if(!localReject&&calls!==1){
    if(output){fs.mkdirSync(output,{recursive:true});await page.screenshot({path:path.join(output,'autofill-repro.png')});}
    throw Error('FAIL '+mode+': populated controls were rejected locally; HTTP login calls='+calls+'; alert='+await page.getByRole('alert').innerText());
   }
   assert.equal(calls,localReject?0:1,mode);assert.equal(csrf,calls,mode);
   if(mode==='blank-after-fill')assert.match(await page.getByRole('alert').innerText(),/nhập đầy đủ/);
   if(mode==='invalid-length')assert.match(await page.getByRole('alert').innerText(),/độ dài/);
   if(mode==='setup-invalid')assert.match(await page.getByRole('alert').innerText(),/12 ký tự/);
   if(!localReject){assert.equal(await page.locator('#password').inputValue(),'');assert.equal(await page.locator('button[type=submit]').isEnabled(),true);}
   if(mode==='retry'){
    await silent({password});await page.locator('button[type=submit]').click();
    await page.waitForFunction(()=>document.querySelector('#password').value==='');assert.equal(calls,2);assert.equal(csrf,2);
   }
   assert.deepEqual(errors,[]);console.log('PASS '+mode);await page.close();
  }
  assert.equal(external,0);console.log('PASS owner form: typed/autofill/Enter/retry/empty/limits/setup; zero external requests');
 }finally{await browser.close();}
})().catch(e=>{console.error(e.message);process.exitCode=1;});
