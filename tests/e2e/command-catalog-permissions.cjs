// Offline compiled UI, synthetic Owner/device; intercept every URL. No live account or tool execution.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {chromium}=require('playwright-core');
const root=path.resolve(process.env.NEXA_PERMISSIONS_ASSETS||'jarvis-web/dist/jarvis-web/browser');
const base='http://127.0.0.1:49174',device='00000000-0000-0000-0000-000000000002';
const items=[['list_open_windows','Xem cửa sổ đang mở'],['focus_window','Chuyển sang cửa sổ đang mở'],['media_control','Điều khiển nhạc'],['lock_screen','Khóa màn hình'],['read_text_file','Đọc tệp văn bản'],['write_clipboard','Chép vào clipboard'],['close_application','Đóng ứng dụng'],['window_control','Điều khiển cửa sổ'],['audio_control','Điều khiển thiết bị âm thanh'],['display_control','Điều khiển hiển thị'],['site_search','Tìm trên website'],['video_control','Điều khiển video YouTube'],['tab_titles','Xem tên các tab'],['media_now_playing','Xem bài đang phát'],['system_info','Thông tin máy'],['network_info','Thông tin kết nối'],['file_control','Tệp và thư mục được phép'],['nexa_control','Điều khiển NEXA']];
const devices=[{id:device,name:'Fixture Agent',status:'ONLINE',version:'fixture',platform:'windows',lastHeartbeatAt:'2026-12-10T08:00:00Z',capabilities:items.map(x=>x[0]),permissionRevision:'1'}];
const catalog=items.map(([code,name])=>({code,name,description:'Synthetic tool',riskLevel:'MEDIUM',enabled:true,timeoutSeconds:30,approvalRequired:true,inputSchema:{required:[],properties:{}},resultFields:{}}));
let permissions=items.map(([code])=>({toolCode:code,allowed:true,supported:true,advancedApplications:false,mode:'ALWAYS_ASK',emptyTrustedScope:false}));
let reads=0,external=0;const writes=[];
(async()=>{
 const browser=await chromium.launch({executablePath:'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:true});
 try{
  const page=await browser.newPage({reducedMotion:'reduce'});const errors=[];page.on('pageerror',e=>errors.push(e.message));
  await page.addInitScript(devices=>{
   window.fixtureStreams=[];window.fixtureActiveStreams=0;
   window.fixtureMounts=0;window.fixtureUnmounts=0;window.fixtureLayoutShift=0;
   const added=new WeakSet(),removed=new WeakSet();
   const panels=node=>node.nodeType===1?[...(node.matches('nexa-settings-permissions')?[node]:[]),...node.querySelectorAll('nexa-settings-permissions')]:[];
   new MutationObserver(records=>{for(const r of records){for(const n of r.addedNodes)for(const p of panels(n))if(!added.has(p)){added.add(p);window.fixtureMounts++;}for(const n of r.removedNodes)for(const p of panels(n))if(!removed.has(p)){removed.add(p);window.fixtureUnmounts++;}}}).observe(document,{childList:true,subtree:true});
   if(PerformanceObserver.supportedEntryTypes.includes('layout-shift'))new PerformanceObserver(list=>{for(const e of list.getEntries())if(!e.hadRecentInput)window.fixtureLayoutShift+=e.value;}).observe({type:'layout-shift'});
   window.EventSource=class extends EventTarget {
    constructor(){super();this.readyState=1;window.fixtureStreams.push(this);window.fixtureActiveStreams++;setTimeout(()=>this.dispatchEvent(new MessageEvent('agent.status',{data:JSON.stringify(devices)})),20);}
    close(){if(this.readyState!==2){this.readyState=2;window.fixtureActiveStreams--;}}
   };
  },devices);
  await page.route('**/*',async route=>{
   const req=route.request(),u=new URL(req.url()),p=u.pathname;
   if(u.origin!==base){external++;return route.abort();}
   if(p==='/api/v1/auth/me')return route.fulfill({json:{id:'00000000-0000-0000-0000-000000000001',username:'fixture-owner'}});
   if(p==='/api/v1/setup/status')return route.fulfill({json:{configured:true}});
   if(p==='/api/v1/auth/csrf')return route.fulfill({json:{headerName:'X-CSRF-Token',token:'fixture-csrf'}});
   if(p==='/api/v1/tools')return route.fulfill({json:catalog});
   if(p===`/api/v1/devices/${device}/permissions`){reads++;return route.fulfill({json:permissions});}
   const match=p.match(/\/permissions\/([^/]+)\/policy$/);
   if(match){assert.equal(req.method(),'PUT');assert.equal(req.headers()['x-csrf-token'],'fixture-csrf');const body=req.postDataJSON(),code=decodeURIComponent(match[1]);assert.ok(items.some(x=>x[0]===code));assert.ok(['BLOCKED','ALWAYS_ASK'].includes(body.mode));writes.push({code,mode:body.mode});const next={...permissions.find(x=>x.toolCode===code),mode:body.mode,allowed:body.mode!=='BLOCKED'};permissions=permissions.map(x=>x.toolCode===code?next:x);return route.fulfill({json:next});}
   if(p.endsWith('/ai-auto-approve'))return route.fulfill({json:{deviceId:device,enabled:false}});
   if(p==='/api/v1/conversations')return route.fulfill({json:[]});
   if(p==='/api/v1/ai/providers/status')return route.fulfill({json:{defaultProvider:'mock',defaultModel:'mock-fixed',providers:[]}});
   if(p==='/api/v1/cloud-consents')return route.fulfill({json:[]});
   if(p==='/api/v1/speech/catalog')return route.fulfill({json:{configured:false,voices:[]}});
   if(p.startsWith('/api/')||p.startsWith('/_desktop/'))return route.fulfill({json:[]});
   if(req.isNavigationRequest())return route.fulfill({path:path.join(root,'index.html'),contentType:'text/html'});
   const file=path.resolve(root,'.'+p);if(!file.startsWith(root+path.sep)||!fs.existsSync(file))return route.fulfill({status:404,body:''});
   return route.fulfill({path:file,contentType:({'.js':'text/javascript','.css':'text/css','.json':'application/json','.svg':'image/svg+xml','.woff2':'font/woff2'})[path.extname(file)]||'application/octet-stream'});
  });
  await page.goto(base+'/settings/quyen');
  const panel=page.locator('nexa-settings-permissions');await panel.getByRole('heading',{name:'Quyền theo công cụ',exact:true}).waitFor();
  for(const [code,title] of items){
   const row=panel.locator('nexa-settings-row').filter({has:page.getByText(title,{exact:true})});assert.equal(await row.count(),1,code);
   assert.equal(await row.getByRole('button',{name:'Tin cậy',exact:true}).count(),0,code);
   for(const [label,mode] of [['Chặn','BLOCKED'],['Luôn hỏi','ALWAYS_ASK']]){
    await row.getByRole('button',{name:label,exact:true}).click();
    await page.waitForFunction(({title,label})=>Array.from(document.querySelectorAll('nexa-settings-row')).find(x=>x.querySelector('.row-title')?.textContent.trim()===title)?.querySelector('button[aria-pressed=true]')?.textContent.trim()===label,{title,label});
    assert.deepEqual(writes.at(-1),{code,mode});
   }
  }
  assert.equal(writes.length,36);
  permissions=permissions.map((x,i)=>i===0?{...x,emptyTrustedScope:true}:x);
  const revisionReads=reads;
  await page.evaluate(devices=>window.fixtureStreams.at(-1).dispatchEvent(new MessageEvent('agent.status',{data:JSON.stringify(devices.map(x=>({...x,permissionRevision:'2'})))})),devices);
  await page.waitForFunction(()=>document.querySelectorAll('[aria-labelledby=catalog-automation-title] button').length===37);
  assert.ok(reads>revisionReads);
  const trustedRow=panel.locator('nexa-settings-row').filter({has:page.getByText(items[0][1],{exact:true})});
  assert.equal(await trustedRow.getByRole('button',{name:'Tin cậy',exact:true}).count(),1);
  const before=reads;const stablePanel=await panel.elementHandle();
  const focusBefore=await page.evaluate(()=>{window.fixtureLayoutShift=0;window.fixtureFocused=document.activeElement;return scrollY;});
  await page.evaluate(()=>{window.fixtureHeartbeat=setInterval(()=>window.fixtureStreams.at(-1).dispatchEvent(new MessageEvent('stream.keepalive')),1000);});
  await page.waitForTimeout(30_000);await page.evaluate(()=>clearInterval(window.fixtureHeartbeat));assert.equal(reads,before,'idle/heartbeat must not reload permissions');
  assert.equal(await stablePanel.evaluate(el=>el.isConnected),true);
  const idle=await page.evaluate(()=>({layoutShifts:window.fixtureLayoutShift,focusPreserved:document.activeElement===window.fixtureFocused,scrollY}));
  assert.equal(idle.layoutShifts,0);assert.equal(idle.focusPreserved,true);assert.ok(Math.abs(idle.scrollY-focusBefore)<=1);
  const spa=async url=>{await page.evaluate(url=>{history.pushState(null,'',url);dispatchEvent(new PopStateEvent('popstate'));},url);};
  for(let i=0;i<10;i++){await spa('/settings/chung');await page.locator('nexa-settings-general').waitFor();await spa('/settings/quyen');await panel.getByRole('heading',{name:'Quyền theo công cụ',exact:true}).waitFor();}
  assert.equal(await page.evaluate(()=>window.fixtureActiveStreams),1);assert.equal(await page.evaluate(()=>window.fixtureStreams.length),1);
  assert.equal(writes.length,36);assert.equal(external,0);assert.deepEqual(errors,[]);
  const metrics={tools:items.length,policyUpdates:writes.length,permissionsReads:reads,idlePermissionsRequests:reads-before-10,sseConnections:await page.evaluate(()=>window.fixtureStreams.length),activeSse:await page.evaluate(()=>window.fixtureActiveStreams),mounts:await page.evaluate(()=>window.fixtureMounts),unmounts:await page.evaluate(()=>window.fixtureUnmounts),idle,externalRequests:external};
  assert.equal(metrics.mounts,11);assert.equal(metrics.unmounts,10);
  if(process.env.NEXA_PERMISSIONS_OUTPUT){fs.mkdirSync(process.env.NEXA_PERMISSIONS_OUTPUT,{recursive:true});fs.writeFileSync(path.join(process.env.NEXA_PERMISSIONS_OUTPUT,'permission-browser-metrics.json'),JSON.stringify(metrics,null,2));}
  console.log('PASS 18 tools rendered; 36 correct CSRF policy updates; trusted follows server flag; 30s idle/heartbeat no reload; 10 SPA round trips; one SSE; zero external requests.');
 }finally{await browser.close();}
})().catch(e=>{console.error(e.message);process.exitCode=1;});
