const {chromium}=require('playwright-core'),assert=require('node:assert/strict'),path=require('path'),fs=require('fs');
(async()=>{
 const browser=await chromium.launch({channel:'msedge',headless:true,args:['--disable-background-networking','--host-resolver-rules=MAP * ~NOTFOUND']});
 try{
 const root=path.resolve(process.argv[2]), origin='http://127.0.0.1:8080',page=await browser.newPage();
 let loaded = false;
 const device='00000000-0000-4000-8000-000000000001',writes=[],errors=[];
 let rows=[];
 page.setDefaultTimeout(4500);
 page.on('pageerror',e=>errors.push(e.message.slice(0,90)));
 await page.addInitScript(()=>{
   window.EventSource=class extends EventTarget{constructor(url){super();if(url.includes("devices/events"))window.feed=this;}close(){}};
 });
 await page.route('**/*',async route=>{
   const req=route.request(),url=new URL(req.url()),p=url.pathname;
   if(url.origin!==origin){errors.push('offsite');return route.abort()}
   const ok=json=>route.fulfill({json});
   if(p==='/api/v1/devices/'+device+'/workflows'){
     if(req.method()==='GET'){loaded=true;return ok(rows);}
   }
   if(req.method()!=='GET'){
     writes.push([req.method(),p,req.headers()['x-test']]);
     if(!p.startsWith('/api/v1/devices/'+device+'/workflows'))return route.abort();
     rows=req.method()==='DELETE'?[]:[{id:'flow',spec:req.postDataJSON()}];
     return ok(rows[0]||{});
   }
   if(p.startsWith('/api/v1/voice/devices/'))return ok({groqAsr:true,enabled:true,background:false});
   if(p==='/api/v1/ai/issues'){
     const perf={prompt:'a'.repeat(64),catalog:'c'.repeat(64),total:20,succeeded:10,failed:10,measured:1,tokens:321,meanMillis:120};
     return ok({groups:[],days:30,occurrenceCount:0,truncated:false,performance:[perf,{...perf,prompt:'b'.repeat(64),failed:1,succeeded:19}]});
   }
   if(p==='/api/v1/auth/csrf')return ok({headerName:'X-TEST',token:'fixture'});
   if(p==='/api/v1/auth/me')return ok({id:'owner',username:'demo'});
   if(p==='/api/v1/setup/status')return ok({configured:true});
   if(p==='/api/v1/ai/providers/status')return ok({providers:[]});
   if(p==='/api/v1/memories')return ok({items:[],enabled:true,limit:50});
   if(p.startsWith('/api/')||p.startsWith('/_desktop/'))return ok([]);
   const file=path.resolve(root,p.includes('.')?p.slice(1):'index.html');
   return file.startsWith(root+path.sep)&&fs.existsSync(file)?route.fulfill({path:file}):route.abort();
 });
 await page.goto(origin+'/settings/bo-nho');
 await page.waitForFunction(()=>!!window.feed);
 const emit=id=>page.evaluate(id=>window.feed.dispatchEvent(new MessageEvent('agent.status',{data:JSON.stringify([{id,name:'Fixture',status:'ONLINE',capabilities:[]}])})),id);
 await emit(device);
 const panel=page.locator('nexa-workflows');
 await panel.locator('[name=name]').fill('Giờ học');
 await panel.locator('textarea').fill('Mở trình duyệt\nKiểm tra pin');
 await panel.locator('select').selectOption('TIME');
 await panel.locator('[name=value]').fill('08:00');
 await panel.getByText('Lưu quy trình').click();
 await panel.getByText('Tạm dừng').click();
 await panel.getByText('Bật',{exact:true}).waitFor();
 assert.equal(rows[0].spec.enabled,false);
 assert.equal(rows[0].spec.value,'08:00');
 await panel.getByText('Sửa',{exact:true}).click();
 assert.equal(await panel.locator('[name=name]').inputValue(),'Giờ học');
 page.on('dialog',d=>d.accept());
 await panel.getByText('Xóa',{exact:true}).click();
 await panel.locator('strong').waitFor({state:'detached'});
 assert.deepEqual(writes.map(([method,,csrf])=>[method,csrf]),[['POST','fixture'],['PUT','fixture'],['DELETE','fixture']]);
 rows=[{id:'fixture',spec:{name:'Giờ học',command:'Kiểm tra pin',enabled:true,trigger:'MANUAL',value:''}}];
 loaded=false;
 await page.goto(origin+'/ambient');
 await page.waitForFunction(()=>!!window.feed);
 await emit(device);
 for(let i=0;i<40 && !loaded;i++) await page.waitForTimeout(50);
 assert.ok(loaded);
 await page.evaluate(device=>window.feed.dispatchEvent(new MessageEvent('voice.status',{data:JSON.stringify([{
   id:'fixture',state:'FINAL',device,transcript:'Giờ học.',at:Date.now()
 }])})),device);
 await page.locator('textarea').first().waitFor();
 assert.equal(await page.locator('textarea').first().inputValue(),'Kiểm tra pin');
 assert.equal(writes.length,3);
 console.log('PASS synthetic voice alias to Ambient draft, no automatic submission');
 await emit('00000000-0000-4000-8000-000000000002');
 await page.waitForFunction(()=>!document.querySelector('textarea')?.value);
 console.log('PASS device change clears workflow preview');
 await emit(device);
 const voice=state=>page.evaluate(([device,state])=>window.feed.dispatchEvent(new MessageEvent('voice.status',{data:JSON.stringify([{
   id:'next',state,device,level:7,transcript:'',at:Date.now()
 }])})),[device,state]);
 await voice('LISTENING');
 const ring=page.locator('.voice-ring');
 await ring.waitFor();
 assert.ok(Number(await ring.evaluate(el=>el.style.opacity))>0.8);
 await page.getByText('Nghe thêm 2 lượt',{exact:true}).click();
 await page.getByText('Tắt nối tiếp',{exact:true}).waitFor();
 await voice('CANCELLED');
 await page.getByText('Tắt nối tiếp',{exact:true}).waitFor({state:'detached'});
 assert.equal(writes.length,3);
 console.log('PASS opt-in during listening, cancellation without restart');
 await ring.waitFor({state:'detached'});
 await page.goto(origin+'/');
 await page.waitForFunction(()=>!!window.feed);
 await emit(device);
 const battery=()=>page.evaluate(device=>window.feed.dispatchEvent(new MessageEvent('tool.status',{data:JSON.stringify([{
   id:'sample',deviceId:device,toolCode:'get_battery_information',status:'SUCCEEDED',
   execution:{finishedAt:new Date().toISOString(),output:{available:true,charging:false,acConnected:false,percent:12}}
 }])})),device);
 await battery();
 await page.getByText(/12% pin/).waitFor();
 await page.getByText('Ẩn loại này 1 giờ').click();
 await battery();
 await page.getByText(/12% pin/).waitFor({state:'detached'});
 await page.goto(origin+'/settings/chan-doan');
 await page.getByText(/So sánh prompt và catalog/).click();
 await page.getByText(/Tỷ lệ lỗi cao hơn/).waitFor();
 assert.equal(writes.length,3);
 console.log('PASS audio ring, battery and suppression, diagnostics comparison');
 assert.deepEqual(errors,[]);
 console.log('PASS Edge workflow mock create, disable, edit, delete, CSRF, no dispatch');
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
