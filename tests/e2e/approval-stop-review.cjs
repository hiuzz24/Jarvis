const fs=require('fs'),path=require('path'),assert=require('assert/strict');
const {chromium}=require('../../.local/mcp/node_modules/playwright-core');
(async()=>{
 const root=path.resolve(process.argv[2]), evidence=path.resolve(process.argv[3]);
 fs.mkdirSync(path.join(evidence,'browser-tmp'),{recursive:true});process.env.TEMP=process.env.TMP=process.env.TMPDIR=path.join(evidence,'browser-tmp');
 const browser=await chromium.launch({executablePath:'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:true,args:['--disable-background-networking']});
 const mutations=[],errors=[],blocked=[];let failDecision=false;
 try{
 const page=await browser.newPage({viewport:{width:800,height:650}});
 page.on('pageerror',e=>errors.push(e.message));
 await page.addInitScript(()=>{window.__streams=[];window.EventSource=class extends EventTarget{constructor(){super();window.__streams.push(this);setTimeout(()=>this.dispatchEvent(new MessageEvent('agent.status',{data:JSON.stringify([{id:'device-fixture',name:'Fixture',status:'ONLINE'}])})),50)}close(){}}});
 await page.route('**/*',async route=>{
  const req=route.request(),url=new URL(req.url()),p=url.pathname;
  if(url.origin!=='https://nexa-fixture.test'){blocked.push(url.origin);return route.abort()}
  let json;
  if(p==='/api/v1/auth/me')json={id:'fixture-owner',username:'Fixture'};
  else if(p==='/api/v1/auth/csrf')json={headerName:'X-CSRF-Token',token:'fixture'};
  else if(p==='/api/v1/conversations')json=[];
  else if(p==='/api/v1/ai/providers/status')json={providers:[]};
  else if(p.startsWith('/api/v1/approvals/')){mutations.push({path:p,method:req.method()});return route.fulfill({status:failDecision?503:200,json:{}})}
  else if(p.startsWith('/api/')||p.startsWith('/_desktop/'))json=[];
  else {const f=path.resolve(root,req.isNavigationRequest()?'index.html':'.'+p);if(!f.startsWith(root+path.sep)||!fs.existsSync(f))return route.fulfill({status:404,body:''});return route.fulfill({path:f,contentType:({'.js':'text/javascript','.css':'text/css','.html':'text/html'})[path.extname(f)]||'application/octet-stream'})}
  return route.fulfill({json});
 });
 await page.goto('https://nexa-fixture.test/');
 await page.locator('.skydive-stage').waitFor();
 const request=(id)=>({id:'request-'+id,deviceId:'device-fixture',deviceName:'Fixture',toolCode:'window_input_action',arguments:{app:'Synthetic Editor',action:'type',text:'SYNTHETIC TEXT',effect_class:'LOCAL_UI'},riskLevel:'MEDIUM',status:'PENDING_APPROVAL',createdAt:new Date().toISOString(),approval:{id:'approval-'+id,status:'PENDING',expiresAt:new Date(Date.now()+60000).toISOString()},execution:null});
 const emit=async(value)=>page.evaluate(value=>window.__streams.forEach(s=>s.dispatchEvent(new MessageEvent('tool.status',{data:JSON.stringify([value])}))),value);
 await emit({...request('other-device'),deviceId:'another-device'});await page.waitForTimeout(100);assert.equal(await page.locator('.approval-card').count(),0,'Do not offer approvals for another device');
 await emit(request('deny'));await page.locator('.approval-card').waitFor();
 assert.match(await page.locator('.approval-card').innerText(),/SYNTHETIC TEXT/);
 await page.locator('.btn-deny').click();await page.locator('.approval-card').waitFor({state:'detached'});
 assert.deepEqual(mutations,[{path:'/api/v1/approvals/approval-deny/deny',method:'POST'}]);
 failDecision=true;await emit(request('error'));await page.locator('.approval-card').waitFor();await page.locator('.btn-deny').click();
 await page.waitForFunction(()=>document.body.innerText.includes('Chưa xác nhận được quyết định'));
 assert.equal(await page.locator('.approval-card').count(),1,'Failed deny must retain approval');
 failDecision=false;await page.locator('.btn-approve').click();await page.locator('.approval-card').waitFor({state:'detached'});
 assert.equal(mutations.at(-1).path,'/api/v1/approvals/approval-error/approve');
 await emit(request('stop'));await page.locator('.approval-card').waitFor();
 await page.locator('.skydive-stage').hover();await page.getByRole('button',{name:'Dừng khẩn cấp',exact:true}).click();
 await page.locator('.approval-card').waitFor({state:'detached'});
 await emit(request('stop'));await page.waitForTimeout(150);
 assert.equal(await page.locator('.approval-card').count(),0,'Stale SSE must not restore approval after local Stop');
 assert.equal(mutations.length,3,'Stop must not fabricate approval/deny requests');
 assert.deepEqual(errors,[]);assert.deepEqual(blocked,[]);
 const result={status:'PASS',checks:7,computerUse:false,externalRequests:0,scope:'Built Angular UI + mocked API/SSE; not physical Agent halt',mutations};
 fs.writeFileSync(path.join(evidence,'approval-browser-result.json'),JSON.stringify(result,null,2));console.log(JSON.stringify(result));
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
