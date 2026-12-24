const {chromium}=require('playwright-core'),assert=require('node:assert/strict'),path=require('path'),fs=require('fs');
(async()=>{
 const browser=await chromium.launch({channel:'msedge',headless:true,args:['--disable-background-networking','--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1']});
 try{
 const root=path.resolve(process.argv[2]||'jarvis-web/dist/jarvis-web/browser'),origin='http://127.0.0.1:8080';
 const page=await browser.newPage();
 page.setDefaultTimeout(6000);
 let count=0,offsite=0,errors=0;
 const manual=[],speech=[];
 let wakeId='',wakeReads=0;
 page.on('pageerror',e=>{errors++;console.log(e.name,e.message.slice(0,90))});
 await page.addInitScript(()=>{
   window.EventSource=class extends EventTarget{constructor(url){super();if(url.includes("devices/events"))window.feed=this;}close(){}};
   window.mode='monitor';window.stopped=0;
   Object.defineProperty(navigator.mediaDevices,'getDisplayMedia',{value:async constraints=>{
     if(constraints.audio!==false)throw Error();
     const c=document.createElement('canvas');c.width=320;c.height=200;
     const ctx=c.getContext('2d');ctx.fillStyle='white';ctx.fillRect(0,0,320,200);
     const stream=c.captureStream(5),track=stream.getVideoTracks()[0],stop=track.stop.bind(track);
     window.testTrack=track;
     window.resizeFixture=()=>{c.width=480;track.requestFrame()};
     window.replaceFixture=()=>{stream.addTrack(track.clone())};
     window.drawChange=()=>{ctx.fillStyle='black';ctx.fillRect(80,60,100,40);track.requestFrame()};
     track.getSettings=()=>({displaySurface:window.mode});
     track.stop=()=>{stop();window.stopped++};
     setTimeout(()=>track.requestFrame(),100);
     return stream;
   }});
 });
 await page.route('**/*',async route=>{
   const req=route.request(),url=new URL(req.url()),p=url.pathname;
   if(url.origin!==origin){offsite++;return route.abort()}
   if(p==='/api/v1/conversations')return route.fulfill({json:[{id:'demo',title:'Demo',updatedAt:new Date().toISOString()}]});
   if(p==='/api/v1/conversations/demo/messages')return route.fulfill({json:[{id:'failed1',provider:'deepseek',model:'fixture',status:'FAILED',errorCode:'TAB_NOT_FOUND',input:'Fixture',reply:'Fixture',tool:null,toolResult:null}]});
   if(p==='/api/v1/ai/tasks/failed1')return route.fulfill({json:{id:'failed1',conversationId:'demo',state:'PARTIALLY_SUCCEEDED',steps:[
     {id:'a',position:0,code:'browser_open_in',arguments:{browser:'chrome'},state:'SUCCEEDED',errorCode:null},
     {id:'b',position:1,code:'personal_tab',arguments:{browser:'brave',action:'resume'},state:'FAILED',errorCode:'TAB_NOT_FOUND'}
   ]}});
   if(p.startsWith('/api/v1/voice/devices/')&&p.includes('/vision')){
     const device=p.split('/')[5];
     if(req.method()==='POST')assert.equal(req.headers()['x-test'],'csrf-fixture');
     if(p.endsWith('/stop')){speech.push('stop');return route.fulfill({status:204});}
     if(p.endsWith('/wake')){
       speech.push('wake');wakeId=req.postDataJSON().id;
       return route.fulfill({json:{device,id:wakeId,state:'WAITING_WAKE'}});
     }
     if(p.endsWith('/'+wakeId)&&wakeReads++===0)return route.fulfill({json:{device,id:wakeId,state:'ACTIVATED'}});
     if(req.method()==='POST'){
       speech.push('start');return route.fulfill({json:{device,id:req.postDataJSON().id,state:'STARTING'}});
     }
     return route.fulfill({json:{device,id:p.split('/').at(-1),state:'FINAL',transcript:'Synthetic vision question'}});
   }
   if(p==='/api/v1/tool-requests'){
     const body=req.postDataJSON();
     assert.equal(req.headers()['x-test'],'csrf-fixture');assert.ok(req.headers()['idempotency-key']);
     manual.push(body);
     return route.fulfill({status:201,json:{...body,id:'fixture',status:'PENDING_APPROVAL'}});
   }
   if(p==='/api/v1/ai/vision'){
     count++;const body=req.postDataJSON();
     assert.equal(req.headers()['x-test'],'csrf-fixture');assert.equal(body.shareImage,true);
     assert.deepEqual(Object.keys(body).sort(),['jpeg','question','shareImage']);
     assert.doesNotMatch(body.question,/Ưu tiên vùng/);
     const pixels=await page.evaluate(async jpeg=>{
       const img=new Image();img.src='data:image/jpeg;base64,'+jpeg;await img.decode();
       const c=document.createElement('canvas');c.width=img.width;c.height=img.height;
       const ctx=c.getContext('2d');ctx.drawImage(img,0,0);
       return [img.width,img.height,ctx.getImageData(15,15,1,1).data[0]];
     },body.jpeg);
     assert.deepEqual(pixels,[Math.floor(width/3),Math.floor(height/3),0]);
     return route.fulfill({json:{answer:'Synthetic answer <button>Test</button>'}});
   }
   if(p==='/api/v1/auth/csrf')return route.fulfill({json:{headerName:'X-TEST',token:'csrf-fixture'}});
   if(p==='/api/v1/auth/me')return route.fulfill({json:{id:'owner',username:'demo'}});
   if(p==='/api/v1/setup/status')return route.fulfill({json:{configured:true}});
   if(p==='/_desktop/version')return route.fulfill({headers:{'x-jarvis-desktop-shell':'1'},json:{application:'NEXA'}});
   if(p==='/api/v1/ai/providers/status')return route.fulfill({json:{providers:[]}});
   if(p.startsWith('/api/')||p.startsWith('/_desktop/'))return route.fulfill({json:[]});
   const file=path.resolve(root,p==='/'?'index.html':p.slice(1));
   return file.startsWith(root+path.sep)&&fs.existsSync(file)?route.fulfill({path:file}):route.abort();
 });
 await page.goto(origin+'/');
 const open=page.getByRole('button',{name:'Hỏi về màn hình'}).first();
 await open.click();
 const dialog=page.locator('nexa-vision dialog');
 await dialog.waitFor();
 const capture=dialog.getByText('Chụp cửa sổ');
 await capture.click();await dialog.getByText(/không nhận toàn bộ/).waitFor();
 assert.equal(await page.evaluate(()=>window.stopped),1);
 await page.evaluate(()=>window.mode='window');await capture.click();
 const canvas=dialog.locator('canvas');await canvas.waitFor();
 assert.equal(await page.evaluate(()=>window.stopped),2);
 const checkbox=dialog.locator('input[type=checkbox]'),send=dialog.getByText('Gửi ảnh và câu hỏi');
 const auto=dialog.getByText('Tự chụp khi có thay đổi',{exact:true});
 await auto.click();
 const stop=dialog.getByText('Dừng theo dõi',{exact:true});
 await stop.waitFor();
 await stop.click();
 await stop.waitFor({state:'hidden'});
 assert.equal(await page.evaluate(()=>window.testTrack.readyState),'ended');
 assert.equal(await canvas.isVisible(),false);
 await auto.click();await stop.waitFor();
 await page.evaluate(()=>window.drawChange());
 await canvas.waitFor();
 const shot=await canvas.evaluate(c=>[c.width,c.height,c.getContext('2d').getImageData(c.width/2,c.height/2,1,1).data[0]]);
 assert.deepEqual(shot,[132,72,0]);
 assert.equal(await page.evaluate(()=>window.testTrack.readyState),'ended');
 assert.equal(count,0);assert.ok(await send.isDisabled());assert.ok(!await checkbox.isChecked());
 await auto.click();await stop.waitFor();
 await page.evaluate(()=>window.testTrack.stop());
 await stop.waitFor({state:'hidden'});assert.equal(await canvas.isVisible(),false);
 assert.equal(count,0);
 console.log('PASS auto capture, local crop, consent reset, stop and revoked track');
 await capture.click();await canvas.waitFor();
 assert.ok(await send.isDisabled());
 await checkbox.check();
 const cleared=async()=>{await dialog.locator('input[type=checkbox]:not(:checked)').waitFor();assert.ok(!await checkbox.isChecked());};
 const comparison=dialog.locator('input[type=file]').last();
 const fixture=async(w,paint)=>Buffer.from(await page.evaluate(([w,paint])=>{
    const c=document.createElement('canvas');c.width=w;c.height=200;
    const ctx=c.getContext('2d');ctx.fillStyle='white';ctx.fillRect(0,0,w,200);
    if(paint){ctx.fillStyle='black';ctx.fillRect(0,0,80,50);}
    return c.toDataURL().split(',')[1];
 },[w,paint]),'base64');
 const compare=async(w,paint)=>comparison.setInputFiles({name:'fixture.png',mimeType:'image/png',buffer:await fixture(w,paint)});
 await compare(200,false);await dialog.getByText(/cùng kích thước/).waitFor();
 await compare(320,false);await dialog.getByText(/Khác 0,0%/).waitFor();
 await compare(320,true);await dialog.getByText(/trên trái.*Ảnh thứ hai/).waitFor();
 assert.equal(await dialog.locator('.marked').count(),1);assert.equal(count,0);
 assert.ok(!await checkbox.isChecked());
 await checkbox.check();
 await dialog.getByText('Cắt vùng thay đổi',{exact:true}).click();
 await cleared();
 assert.deepEqual(await canvas.evaluate(c=>[c.width,c.height,c.getContext('2d').getImageData(5,5,1,1).data[0]]),[80,50,255]);
 await capture.click();await canvas.waitFor();await compare(320,true);
 await dialog.getByText('Bỏ so sánh').click();
 await checkbox.check();await dialog.getByText('Đọc chữ',{exact:true}).click();
 await cleared();assert.match(await dialog.locator('textarea').inputValue(),/Chép lại/);
 await checkbox.check();await dialog.getByText('Tìm nút video và tập tiếp').click();
 await cleared();assert.match(await dialog.locator('textarea').inputValue(),/lưới 3×3/);assert.equal(count,0);
 await dialog.getByText('Tìm nút và menu').click();assert.equal(count,0);
 await dialog.getByText('Chỉ vùng cần hỏi',{exact:true}).click();
 await dialog.getByText('Bỏ lưới',{exact:true}).click();
 await dialog.locator('.grid').waitFor({state:'detached'});
 assert.equal(await dialog.locator('.grid').count(),0);
 await checkbox.check();await canvas.scrollIntoViewIfNeeded();
 console.log('PASS local comparison, mismatched size, zone, presets, grid exit, no upload');
 const b=await canvas.boundingBox();
 await page.mouse.move(b.x+20,b.y+20);await page.mouse.down();await page.mouse.move(b.x+160,b.y+110);await page.mouse.up();
 await cleared();assert.equal(count,0);
 await checkbox.check();await dialog.getByText('Cắt ảnh',{exact:true}).click();
 await cleared();await dialog.getByText('Hủy cắt',{exact:true}).waitFor();assert.ok(await send.isDisabled());await canvas.scrollIntoViewIfNeeded();
 const r=await canvas.boundingBox();
 await page.mouse.move(r.x+r.width*.03,r.y+r.height*.03);await page.mouse.down();
 await page.mouse.move(r.x+r.width*.82,r.y+r.height*.85);await page.mouse.up();
 const width=await canvas.evaluate(c=>c.width);assert.ok(width>240 && width<260);
 assert.ok(!await checkbox.isChecked());assert.equal(count,0);
 await checkbox.check();await dialog.getByText('Chỉ vùng cần hỏi',{exact:true}).click();
 await cleared();assert.ok(await checkbox.isDisabled());assert.ok(await send.isDisabled());
 const height=await canvas.evaluate(c=>c.height);
 await dialog.getByRole('button',{name:'Vùng trên trái'}).click();
 await cleared();
 await dialog.getByText('Cắt ô đã chọn').click();
 await cleared();
 assert.equal(await dialog.locator('.grid').count(),0);
 assert.equal(count,0);
 await checkbox.check();await send.click();await dialog.locator('article').waitFor();
 assert.equal(await dialog.locator('article button').count(),0);assert.equal(count,1);
 assert.ok(!await checkbox.isChecked());
 await dialog.getByText('Đóng',{exact:true}).click();await open.click();await dialog.waitFor();
 assert.ok(!await dialog.locator('canvas').isVisible());
 const emit=(name,data)=>page.evaluate(([name,data])=>window.feed.dispatchEvent(
   new MessageEvent(name,{data:JSON.stringify(data)})),[name,data]);
 const deviceId='00000000-0000-4000-8000-000000000001';
 await dialog.getByText('Đóng',{exact:true}).click();
 await emit('agent.status',[{id:deviceId,name:'Fixture',status:'ONLINE',capabilities:['window_assist']}]);
 await open.click();await dialog.waitFor();
 await dialog.getByText('Giữ nguồn 2 phút',{exact:true}).click();
 const stopSource=dialog.getByText('Dừng chia sẻ',{exact:true});
 await stopSource.waitFor();await checkbox.check();
 const before=await page.evaluate(()=>window.stopped);
 await dialog.getByText('Chờ một lần gọi Nexa').click();
 await dialog.getByText(/Hãy gọi/).waitFor();
 await page.evaluate(()=>window.drawChange());
 await dialog.getByText(/Đã nhận câu hỏi/).waitFor();
 assert.equal(await canvas.evaluate(c=>c.getContext('2d').getImageData(100,80,1,1).data[0]),0);
 assert.ok(!await checkbox.isChecked());assert.equal(count,1);
 assert.equal(wakeReads,2);
 await checkbox.check();
 await page.evaluate(()=>window.drawChange());
 await page.waitForTimeout(350);
 await dialog.getByText('Chụp mới và nói').click();
 await dialog.getByText(/Đã nhận câu hỏi/).waitFor();
 assert.equal(await dialog.locator('textarea').inputValue(),'Synthetic vision question');
 assert.equal(await canvas.evaluate(c=>c.getContext('2d').getImageData(100,80,1,1).data[0]),0);
 assert.equal(await page.evaluate(()=>window.stopped),before);
 assert.ok(!await checkbox.isChecked());assert.ok(await send.isDisabled());
 await dialog.getByText('Nói câu hỏi về ảnh').click();
 await dialog.getByText('Dừng mic',{exact:true}).click();
 await stopSource.click();
 assert.equal(await page.evaluate(()=>window.testTrack.readyState),'ended');
 await page.waitForTimeout(250);
 assert.deepEqual(speech,['wake','stop','start','stop','start','stop']);
 assert.equal(count,1);assert.equal(manual.length,0);
 console.log('PASS retained source, voice draft, no replay, explicit mic and share stop');
 await dialog.getByText('Bỏ ảnh',{exact:true}).click();
 for (const change of ['monitor','browser','resize','replace','send']) {
   await page.evaluate(()=>window.mode='window');
   await dialog.getByText('Giữ nguồn 2 phút',{exact:true}).click();
   await stopSource.waitFor();
   await checkbox.check();
   await page.evaluate(change=>{
     if(change==='send'){
       window.mode='monitor';
       // Trigger in the same task, before the polling timer can invalidate the preview.
       document.querySelector('nexa-vision dialog button.nx-btn.primary:not(.sm)').click();
     }else if(change==='resize')window.resizeFixture();
     else if(change==='replace')window.replaceFixture();
     else window.mode=change;
   },change);
   await stopSource.waitFor({state:'hidden',timeout:2500});
   assert.equal(await page.evaluate(()=>window.testTrack.readyState),'ended');
   assert.equal(await canvas.isVisible(),false);
   assert.equal(count,1);
 }
 await page.evaluate(()=>window.mode='window');
 console.log('PASS source switch, resize and track replacement revoke preview and consent');
 const panel=dialog.locator('nexa-window-assist');
 await panel.locator('summary').click();
 await panel.getByText('Kiểm tra cửa sổ',{exact:true}).click();
 await dialog.waitFor({state:'hidden'});
 const request=action=>({deviceId,toolCode:'window_assist',arguments:{action,query:'Notepad'}});
 assert.deepEqual(manual,[request('inspect')]);
 const receipt=documents=>[{...request('inspect'),id:'fixture',status:'SUCCEEDED',updatedAt:new Date().toISOString(),
   execution:{output:{buttons:4,inputs:1,tabs:2,documents,focused:false}}}];
 await emit('tool.status',receipt(2));await open.click();await panel.locator('summary').click();
 const focus=panel.getByRole('button',{name:'Đặt tiêu điểm vào vùng văn bản'});
 assert.equal(await focus.count(),0);
 await emit('tool.status',receipt(1));await focus.waitFor();
 await panel.locator('select').selectOption({label:'Word'});assert.equal(await focus.count(),0);
 await panel.locator('select').selectOption({label:'Notepad'});await focus.click();
 await dialog.waitFor({state:'hidden'});assert.deepEqual(manual,[request('inspect'),request('focus_editor')]);
 await open.click();await panel.locator('summary').click();
 await panel.locator('select').selectOption({label:'Brave'});
 assert.equal(await focus.count(),0);
 await panel.getByRole('button',{name:'Kiểm tra cửa sổ'}).click();
 await dialog.waitFor({state:'hidden'});
 assert.deepEqual(manual.at(-1),{deviceId,toolCode:'window_assist',arguments:{action:'inspect_surface',query:'Brave'}});
 const summary=page.locator('nexa-task-summary');
 await summary.getByText(/Đã xong 1 bước.*Brave/).waitFor();
 const stopped=await page.evaluate(()=>window.stopped);
 await summary.getByText('Kiểm tra cửa sổ hoặc hỏi Vision').click();
 const help=summary.locator('dialog[open]');
 await help.waitFor();
 assert.equal(await help.locator('select').inputValue(),'Brave');
 assert.equal(await help.locator('canvas').isVisible(),false);
 assert.equal(await page.evaluate(()=>window.stopped),stopped);
 await help.getByText('Chụp cửa sổ').click();
 assert.match(await help.locator('textarea').inputValue(),/lưới 3×3/);
 assert.ok(!await help.locator('input[type=checkbox]').isChecked());
 assert.equal(manual.length,3);
 await help.getByText('Đóng',{exact:true}).click();
 console.log('PASS partial recovery without tool receipt, scoped suggestion, no replay or capture');
 assert.equal(count,1);assert.equal(offsite,0);assert.equal(errors,0);
 await open.click();await dialog.waitFor();
 await dialog.getByText('Giữ nguồn 2 phút',{exact:true}).click();
 await stopSource.waitFor();
 await dialog.getByText('Nói câu hỏi về ảnh').click();
 await dialog.getByText('Dừng mic',{exact:true}).waitFor();
 await emit('agent.status',[{id:'00000000-0000-4000-8000-000000000002',name:'Fixture2',status:'ONLINE',capabilities:[]}]);
 await dialog.waitFor({state:'hidden'});
 await page.waitForFunction(()=>window.testTrack.readyState==='ended');
 await page.waitForTimeout(700);
 assert.equal(count,1);assert.equal(manual.length,3);assert.equal(errors,0);
 assert.equal(speech.at(-1),'stop');
 console.log('PASS device switch closes source and drops pending speech');
 console.log('PASS manual inspection, scoped SSE counts, multiple editors blocked, separate focus request');
 console.log('PASS monitor rejection, synthetic capture, track stop, consent reset, black mask, CSRF, text-only, clear');
 }finally{await browser.close()}
})().catch(e=>{console.log(e.stack.slice(0,300));process.exitCode=1});
