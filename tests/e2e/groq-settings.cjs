// Isolated Edge fixture. Every URL is intercepted; no cloud, real account, microphone or Agent.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {chromium}=require('playwright-core');
const root=path.resolve(process.env.NEXA_GROQ_ASSETS||'jarvis-web/dist/jarvis-web/browser'),base='http://127.0.0.1:49176';
const ids=['openai/gpt-oss-120b','openai/gpt-oss-20b','qwen/qwen3.8-27b'],device='00000000-0000-0000-0000-000000000002';
const devices=[{id:device,name:'Fixture Agent',status:'ONLINE',version:'fixture',platform:'windows',capabilities:[],lastHeartbeatAt:'2026-12-10T09:00:00Z'}];
let config={enabled:false,freePlanConfirmed:false,autoFallback:true,modelOrder:[...ids]},voice={enabled:false,background:false,cloudAsr:true,groqAsr:false};
let saves=0,geminiCalls=0,external=0,audioWrites=0;let consents=['groq','qwen','openrouter'].map(provider=>({provider,mode:'ASK',policyVersion:'cloud-text-v1',dataScope:'message,recent-provider-context,tool-catalog,verified-results',revision:0}));
const view=()=>({config,credentialConfigured:true,currentModel:null,states:[],limits:{[ids[0]]:{remainingRequests:0,remainingTokens:100,resetRequests:'1h',resetTokens:'1m',observedAt:'2026-12-10T09:00:00Z'}},availableModels:ids});
(async()=>{
 const browser=await chromium.launch({executablePath:'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:true});
 try{
 const page=await browser.newPage({viewport:{width:1280,height:900},serviceWorkers:'block'});const errors=[];page.on('pageerror',e=>errors.push(e.message));
 await page.addInitScript(({device,devices})=>{
  localStorage.setItem('jarvis.ui.preferredDevice',device);
  window.EventSource=class extends EventTarget{constructor(){super();this.readyState=1;setTimeout(()=>this.dispatchEvent(new MessageEvent('agent.status',{data:JSON.stringify(devices)})),20);}close(){this.readyState=2;}};
 },{device,devices});
 await page.route('**/*',async route=>{
  const req=route.request(),u=new URL(req.url()),p=u.pathname;if(u.origin!==base){external++;return route.abort();}
  if(p==='/api/v1/auth/me')return route.fulfill({json:{id:'00000000-0000-0000-0000-000000000001',username:'fixture-owner'}});
  if(p==='/api/v1/setup/status')return route.fulfill({json:{configured:true}});
  if(p==='/api/v1/auth/csrf')return route.fulfill({json:{headerName:'X-CSRF-Token',token:'fixture-csrf'}});
  if(p==='/api/v1/ai/groq/settings'){
   if(req.method()==='PUT'){assert.equal(req.headers()['x-csrf-token'],'fixture-csrf');config=req.postDataJSON();assert(!JSON.stringify(config).includes('apiKey'));saves++;}
   return route.fulfill({json:view()});
  }
  if(p==='/api/v1/ai/gemini/settings'){geminiCalls++;return route.fulfill({status:410,json:{}});}
  if(p==='/api/v1/ai/openrouter/settings')return route.fulfill({json:{config:{enabled:false,dataPolicyAccepted:false,autoFallback:true,models:[{id:'example/model:free',format:'TEXT',enabled:true}]},credentialConfigured:false,currentModel:null,states:[],quota:null,observations:[]}});
  if(p==='/api/v1/ai/providers/status')return route.fulfill({json:{defaultProvider:'mock',defaultModel:'mock-fixed',providers:[{id:'mock',model:'mock-fixed',available:true},...ids.map(model=>({id:'groq',model,available:config.enabled&&config.modelOrder.includes(model),reason:null}))]}});
  if(p==='/api/v1/cloud-consents')return route.fulfill({json:consents});
  if(p==='/api/v1/cloud-consents/groq'){assert.equal(req.method(),'PUT');assert.equal(req.headers()['x-csrf-token'],'fixture-csrf');const body=req.postDataJSON();consents=consents.map(c=>c.provider==='groq'?{...c,...body,revision:c.revision+1}:c);return route.fulfill({json:consents[0]});}
  if(p==='/api/v1/voice/devices/'+device)return route.fulfill({json:voice});
  if(p==='/api/v1/voice/devices/'+device+'/groq-asr'){
   assert.equal(req.method(),'PUT');assert.equal(req.headers()['x-csrf-token'],'fixture-csrf');const body=req.postDataJSON();assert.equal(body.allowed,true);voice={...voice,groqAsr:true,cloudAsr:false};audioWrites++;return route.fulfill({json:voice});
  }
  if(p==='/api/v1/speech/catalog')return route.fulfill({json:{configured:false,voices:[]}});
  if(p==='/api/v1/devices')return route.fulfill({json:devices});
  if(p.startsWith('/api/')||p.startsWith('/_desktop/'))return route.fulfill({json:[]});
  if(req.isNavigationRequest())return route.fulfill({path:path.join(root,'index.html'),contentType:'text/html'});
  const file=path.resolve(root,'.'+p);if(!file.startsWith(root+path.sep)||!fs.existsSync(file))return route.fulfill({status:404,body:''});
  return route.fulfill({path:file,contentType:({'.js':'text/javascript','.css':'text/css','.svg':'image/svg+xml','.json':'application/json','.woff2':'font/woff2'})[path.extname(file)]||'application/octet-stream'});
 });
 await page.goto(base+'/settings/ai');const panel=page.locator('nexa-groq-settings');await panel.getByRole('heading',{name:'Groq · GPT-OSS và Qwen'}).waitFor();
 assert.equal(await page.locator('jarvis-gemini-settings').count(),0);assert.equal(await panel.locator('ol li').count(),3);assert.match(await panel.innerText(),/Lượt\/ngày còn 0/);
 await panel.getByRole('checkbox',{name:'Bật Groq',exact:true}).locator('..').click();await panel.locator('.policy input').check();
 await panel.getByRole('checkbox',{name:'Tự chuyển model Groq',exact:true}).locator('..').click();
 await panel.getByRole('button',{name:'Ưu tiên thấp hơn: GPT-OSS 120B · Groq',exact:true}).click();
 await panel.getByRole('button',{name:'Lưu cấu hình Groq',exact:true}).click();await panel.getByText('Đã lưu cấu hình Groq.',{exact:true}).waitFor();
 assert.equal(saves,1);assert.equal(config.enabled,true);assert.equal(config.freePlanConfirmed,true);assert.equal(config.autoFallback,false);assert.equal(config.modelOrder[0],ids[1]);
 await panel.getByRole('button',{name:'Dùng Groq cho hội thoại',exact:true}).click();await page.waitForFunction(id=>localStorage.getItem('nexa.sentient.selectedModel')===id,ids[1]);
 const consent=page.getByLabel('Quyền gửi dữ liệu Groq',{exact:true});assert.equal(await consent.inputValue(),'ASK');await consent.selectOption('ALWAYS');
 await page.waitForFunction(()=>document.querySelector('[aria-label="Quyền gửi dữ liệu Groq"]').value==='ALWAYS');assert.equal(consents.find(c=>c.provider==='qwen').mode,'ASK');
 if(process.env.NEXA_GROQ_SCREENSHOT_DIR){fs.mkdirSync(process.env.NEXA_GROQ_SCREENSHOT_DIR,{recursive:true});await page.screenshot({path:path.join(process.env.NEXA_GROQ_SCREENSHOT_DIR,'groq-settings.png'),fullPage:true});}
 await page.goto(base+'/settings/giong-noi');const audio=page.getByRole('checkbox',{name:'Cho phép gửi âm thanh tới Groq Whisper',exact:true});await audio.waitFor({state:'attached'});assert.equal(await audio.isChecked(),false);
 await audio.locator('..').click();await page.waitForFunction(()=>document.querySelector('[aria-label="Cho phép gửi âm thanh tới Groq Whisper"]').getAttribute('aria-checked')==='true'||document.querySelector('[aria-label="Cho phép gửi âm thanh tới Groq Whisper"]').checked===true);
 assert.equal(audioWrites,1);assert.equal(await page.getByRole('checkbox',{name:'Cho phép gửi âm thanh tới Qwen ASR',exact:true}).isChecked(),false);
 if(process.env.NEXA_GROQ_SCREENSHOT_DIR)await page.screenshot({path:path.join(process.env.NEXA_GROQ_SCREENSHOT_DIR,'groq-voice.png'),fullPage:true});
 assert.equal(geminiCalls,0);assert.equal(external,0);assert.deepEqual(errors,[]);console.log(JSON.stringify({pass:true,textModels:3,geminiCalls,saves,audioWrites,external,csrfVerified:true,cloudConsentSeparate:true}));
 }finally{await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
