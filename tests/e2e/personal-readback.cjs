const {chromium}=require('playwright-core');
const assert=require('node:assert/strict');
(async()=>{
 const {pageAction}=await import(require('node:url').pathToFileURL(require('node:path').resolve('scripts/nexa-browser/page.mjs')).href);
 const options={headless:true,args:['--disable-background-networking']};
 const producer=await chromium.launch({...options,channel:'msedge'});
 const watchdog=setTimeout(()=>producer.close(),15000);
 let bytes;
 try {
  const p=await producer.newPage();
  bytes=await p.evaluate(async()=>{
   const canvas=document.createElement('canvas');canvas.width=320;canvas.height=200;
   const ctx=canvas.getContext('2d'),stream=canvas.captureStream(15);
   const rec=new MediaRecorder(stream,{mimeType:'video/webm;codecs=vp8'}),chunks=[];
   rec.ondataavailable=e=>chunks.push(e.data);
   const done=new Promise(resolve=>rec.onstop=resolve);
   rec.start();
   for(let i=0;i<24;i++){
    ctx.fillStyle=i%2?'navy':'teal';ctx.fillRect(0,0,320,200);
    await new Promise(resolve=>setTimeout(resolve,85));
   }
   rec.stop();await done;stream.getTracks().forEach(t=>t.stop());

   return Array.from(new Uint8Array(await new Blob(chunks).arrayBuffer()));
  });
  assert.ok(bytes.length>100);
 } finally {clearTimeout(watchdog);await producer.close()}
 const browser=await chromium.launch({...options,...(process.argv[2]?{executablePath:process.argv[2]}:{channel:'msedge'})});
 const timer=setTimeout(()=>browser.close(),18000);
 try{
  const p=await browser.newPage();
  const url='https://fixture.invalid/video';
  await p.route('**/*',r=>r.request().url()===url?r.fulfill({contentType:'text/html',body:'<video controls muted width="320" height="200"></video>'}):r.abort());
  await p.goto(url);
  await p.evaluate(async data=>{
   const bounded=async(promise,label)=>Promise.race([promise,new Promise((_,reject)=>setTimeout(()=>reject(Error(label)),5000))]);
   const v=document.querySelector('video');
   const ready=new Promise((resolve,reject)=>{v.onloadeddata=resolve;v.onerror=()=>reject(Error('decode'));});
   v.src=URL.createObjectURL(new Blob([new Uint8Array(data)],{type:'video/webm'}));await bounded(ready,'load timeout');
   const seek=new Promise(resolve=>v.onseeked=resolve);
   v.currentTime=1;await bounded(seek,'seek timeout');
  },bytes);
  const run=action=>p.evaluate('('+pageAction.toString()+')('+JSON.stringify(action)+',"",location.href,Date.now()+1200)');
  for(const action of ['speed_up','quieter','pause','seek_back']){
    const result=await run(action);assert.equal(result.state,'verified',action+' '+result.state);
  }
  await p.evaluate(()=>document.body.append(document.createElement('video')));
  assert.equal((await run('pause')).state,'ambiguous');
  console.log('PASS browser synthetic WebM / speed, volume, pause, seek, ambiguous');
 }finally{clearTimeout(timer);await browser.close()}
})().catch(e=>{console.error(e.message.slice(0,180));process.exitCode=1});
