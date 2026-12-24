// Offline UI regression: every URL is intercepted; no server, cloud, credentials or Owner data.
const fs = require('node:fs'), path = require('node:path'), assert = require('node:assert/strict');
const { chromium } = require('playwright-core');
const root = path.resolve('jarvis-web/dist/jarvis-web/browser');
const base = 'http://127.0.0.1:49172';
const output = path.resolve(process.env.NEXA_OPENROUTER_TEST_OUTPUT || '.local/openrouter-ui-test');
const ids = ['meta/muse-ember-1.1:free','nvidia/nemotron-3.5-super-vl:free','nvidia/nemotron-3-ultra-550b-a55b:free','recursive/flint-v1.1:free','google/gemma-4-31b-it:free'];
let config = { enabled:false, dataPolicyAccepted:false, autoFallback:true, models:ids.map((id,i)=>({id,format:i<2?'JSON_SCHEMA':i===2?'TEXT':'JSON',enabled:true})) };
let reads=0, saves=0, cloudCalls=0, quotaRefreshes=0;
let quota={checkedAt:null,errorCode:'QUOTA_NOT_CHECKED',dailyLimit:null,dailyUsed:null,dailyRemaining:null,stale:false};
const view=()=>({config,credentialConfigured:true,currentModel:null,states:[],quota,observations:config.models.map(m=>({model:m.id,quotaRemaining:null,attempts:0,succeeded:0,failed:0,inputTokens:0,outputTokens:0,unreportedUsage:0,lastError:null,lastAttemptAt:null}))});
(async()=>{
  fs.mkdirSync(output,{recursive:true});
  const browser=await chromium.launch({executablePath:'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:true});
  try {
    const page=await browser.newPage({viewport:{width:1280,height:900},serviceWorkers:'block'});
    const errors=[];page.on('pageerror',e=>errors.push(e.message));
    await page.route('**/*',async route=>{
      const req=route.request(),u=new URL(req.url());
      if(u.origin!==base) {cloudCalls++;return route.abort();}
      const p=u.pathname;
      if(p==='/api/v1/auth/me')return route.fulfill({json:{id:'00000000-0000-0000-0000-000000000001',username:'fixture-owner'}});
      if(p==='/api/v1/setup/status')return route.fulfill({json:{configured:true}});
      if(p==='/api/v1/auth/csrf')return route.fulfill({json:{headerName:'X-CSRF-Token',token:'fixture-csrf'}});
      if(p==='/api/v1/ai/openrouter/settings') {
        if(req.method()==='PUT') {assert.equal(req.headers()['x-csrf-token'],'fixture-csrf');config=req.postDataJSON();saves++;} else reads++;
        return route.fulfill({json:view()});
      }
      if(p==='/api/v1/ai/openrouter/quota/refresh') {
        assert.equal(req.method(),'POST');assert.equal(req.headers()['x-csrf-token'],'fixture-csrf');quotaRefreshes++;
        quota=quotaRefreshes===2 ? {checkedAt:'2026-12-10T07:00:00Z',errorCode:'QUOTA_NOT_REPORTED',dailyLimit:null,dailyUsed:null,dailyRemaining:null,stale:false}
          : quotaRefreshes===3 ? {checkedAt:'2026-12-10T07:00:00Z',errorCode:'PROVIDER_AUTH',dailyLimit:null,dailyUsed:null,dailyRemaining:null,stale:false}
          : {checkedAt:'2026-12-10T07:00:00Z',errorCode:null,dailyLimit:50,dailyUsed:2,dailyRemaining:48,stale:false};
        return route.fulfill({json:view()});
      }
      if(p==='/api/v1/ai/gemini/settings')return route.fulfill({json:{config:{enabled:false,freeTierConfirmed:false,chatProvider:'qwen',chatModel:'gemini-4-hydrogen',plannerModel:'gemini-4-hydrogen',autoFallback:true,temporaryFallback:false,modelOrder:[],enabledModels:[]},credentialConfigured:false,projectRef:'fixture',currentModel:null,models:[],nextPacificReset:'2030-01-01T08:00:00Z'}});
      if(p==='/api/v1/ai/providers/status')return route.fulfill({json:{defaultProvider:'mock',defaultModel:'mock-fixed',providers:[{id:'mock',model:'mock-fixed',available:true,lastCheck:null,reason:null},...config.models.map(m=>({id:'openrouter',model:m.id,available:config.enabled&&m.enabled,reason:null,lastCheck:null}))]}});
      if(p==='/api/v1/cloud-consents')return route.fulfill({json:['qwen','gemini','openrouter'].map(provider=>({provider,mode:'ASK',policyVersion:'cloud-text-v1',dataScope:'message,recent-provider-context,tool-catalog,verified-results',revision:0}))});
      if(p==='/api/v1/speech/catalog')return route.fulfill({json:{configured:false,voices:[]}});
      if(p.startsWith('/api/')||p.startsWith('/_desktop/'))return route.fulfill({json:[]});
      if(req.isNavigationRequest())return route.fulfill({path:path.join(root,'index.html'),contentType:'text/html'});
      const file=path.resolve(root,'.'+p);if(!file.startsWith(root+path.sep)||!fs.existsSync(file))return route.fulfill({status:404,body:''});
      const types={'.js':'text/javascript','.css':'text/css','.svg':'image/svg+xml','.json':'application/json','.woff2':'font/woff2'};
      return route.fulfill({path:file,contentType:types[path.extname(file)]||'application/octet-stream'});
    });
    await page.goto(base+'/settings/ai');
    const panel=page.locator('nexa-openrouter-settings');
    await panel.getByRole('heading',{name:'OpenRouter · Model miễn phí'}).waitFor();
    assert.equal(await panel.locator('ol.models > li').count(),5);
    await panel.getByRole('checkbox',{name:'Bật OpenRouter',exact:true}).locator('..').click();
    await panel.locator('.policy input').check();
    await panel.getByRole('checkbox',{name:'Tự chuyển model OpenRouter',exact:true}).locator('..').click();
    await panel.getByRole('button',{name:/Ưu tiên thấp hơn: Muse Ember/}).click();
    await panel.getByLabel('ID model miễn phí mới').fill('openai/paid');await panel.getByRole('button',{name:'Thêm model',exact:true}).click();
    assert.match(await panel.locator('.error').innerText(),/provider\/model:free/);
    await panel.getByLabel('ID model miễn phí mới').fill('example/future-model:free');await panel.getByRole('button',{name:'Thêm model',exact:true}).click();
    assert.equal(await panel.locator('ol.models > li').count(),6);
    const quotaPanel=panel.getByLabel('Hạn mức miễn phí dùng chung');
    assert.equal(await quotaPanel.locator('dd').first().innerText(),'Chưa có số liệu');
    for(const expected of ['48','Chưa có số liệu','Chưa có số liệu','48']) {
      await panel.getByRole('button',{name:'Kiểm tra hạn mức',exact:true}).click();
      await page.waitForFunction(({expected})=>document.querySelector('.quota dd')?.textContent?.trim()===expected,{expected});
      assert.equal(await panel.getByRole('checkbox',{name:'Bật OpenRouter',exact:true}).isChecked(),true);
      assert.match(await panel.locator('ol.models > li').first().innerText(),/Nemotron 3.5 Super VL/);
    }
    assert.equal(quotaRefreshes,4);
    assert.equal(await panel.locator('ol.models > li').count(),6);
    await panel.getByRole('button',{name:'Lưu cấu hình OpenRouter',exact:true}).click();
    await panel.getByText('Đã lưu thứ tự và cấu hình dự phòng.').waitFor();
    assert.equal(saves,1);assert.equal(config.models[0].id,ids[1]);assert.equal(config.autoFallback,false);assert.equal(config.enabled,true);assert.equal(config.dataPolicyAccepted,true);
    assert.equal(config.models[5].enabled,false);
    await page.waitForTimeout(800);assert.equal(reads,1);
    for(const [name,width,height] of [['desktop',1280,900],['mobile',390,844]]) {
      await page.setViewportSize({width,height});
      await panel.evaluate(el=>el.scrollIntoView({block:'start'}));
      await page.screenshot({path:path.join(output,name+'.png')});
      await panel.getByRole('button',{name:'Lưu cấu hình OpenRouter',exact:true}).scrollIntoViewIfNeeded();
      await page.screenshot({path:path.join(output,name+'-bottom.png')});
    }
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth),false);
    assert.equal(cloudCalls,0);assert.deepEqual(errors,[]);
    console.log('PASS: five models, consent, reorder, fallback toggle, future model, CSRF save, shared quota/unknown/auth states, unsaved edits preserved, desktop/mobile render; zero external requests');
  } finally {await browser.close();}
})().catch(e=>{console.error(e.message);process.exitCode=1;});
