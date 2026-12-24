const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('../../.local/mcp/node_modules/playwright-core');
(async () => {
 const root = path.resolve(process.argv[2]);
 const evidence = path.resolve(process.argv[3]);
 fs.mkdirSync(path.join(evidence,'browser-tmp'),{recursive:true});process.env.TEMP=process.env.TMP=process.env.TMPDIR=path.join(evidence,'browser-tmp');
 const browser = await chromium.launch({
  executablePath: 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  headless: true, args: ['--disable-background-networking'],
 });
 const blocked = [], errors = [], requests = [];
 try {
  const page = await browser.newPage({ viewport: { width: 800, height: 600 } });
  page.on('pageerror', (e) => errors.push(e.message));
  await page.addInitScript(() => {
   Object.defineProperties(window, { __nexaOverlayHost: {value:true} });
   Object.defineProperty(navigator, 'clipboard', {value:{writeText:async(text)=>{window.__copiedNote=text;}}});
   window.EventSource = class extends EventTarget { close() {} };
  });
  await page.route('**/*', async (route) => {
   const req = route.request(), url = new URL(req.url());
   if (url.origin !== 'http://127.0.0.1:14619') { blocked.push(url.origin); return route.abort(); }
   if (url.pathname.startsWith('/_desktop/')) {
    requests.push({ path: url.pathname, method: req.method() });
    return route.fulfill({status:200, contentType:'application/json', headers:{'x-jarvis-desktop-shell':'1','x-jarvis-desktop-token':'synthetic-fixture'}, body:JSON.stringify(url.pathname.endsWith('/version') ? {buildId:'synthetic'} : {ok:true})});
   }
   if (url.pathname.startsWith('/api/')) return route.fulfill({status:403,contentType:'application/json',body:'{}'});
   const rel = decodeURIComponent(url.pathname).slice(1);
   let file = path.resolve(root, rel || 'index.html');
   if (file !== root && !file.startsWith(root + path.sep)) return route.abort();
   if (!fs.existsSync(file) || !fs.statSync(file).isFile()) file = path.join(root,'index.html');
   const ext = path.extname(file);
   const mime = {'.html':'text/html','.js':'application/javascript','.css':'text/css','.json':'application/json','.svg':'image/svg+xml','.woff2':'font/woff2'}[ext] || 'application/octet-stream';
   return route.fulfill({status:200,contentType:mime,body:fs.readFileSync(file)});
  });
  await page.goto('http://127.0.0.1:14619/overlay');
  await page.locator('.overlay-root').waitFor();
  assert.equal(await page.evaluate(()=>getComputedStyle(document.body).backgroundColor),'rgba(0, 0, 0, 0)','Native overlay canvas must be transparent');
  const show = (note) => page.evaluate((note) => window.dispatchEvent(new CustomEvent('nexa-overlay-state',{detail:{notes:[note],shapes:[],cursor:{visible:false,x:0,y:0,clicking:false,stale:false,label:'NEXA'}}})),note);
  const make = (id,text,ms=2000) => ({id,text,x:16,y:78,theme:'light',placement:'top-center',expiresAt:Date.now()+ms});
  const first=make('expiry','Đã nhập. Chưa xác minh kết quả.',900);
  await show(first);
  await assert.doesNotReject(() => page.locator('.skydive-note').waitFor({state:'visible',timeout:1500}));
  await page.waitForTimeout(1200);
  assert.equal(await page.locator('.skydive-note').count(),0,'Comment must expire');
  await show(first);
  await page.waitForTimeout(100);
  assert.equal(await page.locator('.skydive-note').count(),0,'Old native state must not resurrect expired comment');
  await show(make('hover','Đang chờ bạn kiểm tra.',700));
  await page.locator('.skydive-note').hover();
  await page.waitForTimeout(950);
  assert.equal(await page.locator('.skydive-note').count(),1,'Hover pauses reading time');
  await page.mouse.move(0,0);
  await page.waitForTimeout(1000);
  assert.equal(await page.locator('.skydive-note').count(),0,'Expiry resumes after hover');
  const full='Chưa xác minh kết quả. Tôi đã dừng để bạn kiểm tra. ' + 'Thông tin chi tiết có dấu và emoji 🧑‍💻 vẫn đầy đủ. '.repeat(35) + 'KẾT THÚC ĐẦY ĐỦ.';
  await page.setViewportSize({width:320,height:240});
  await show(make('detail',full,12000));
  assert.equal(await page.locator('.note-body').innerText(),'Chưa xác minh kết quả. Tôi đã dừng để bạn kiểm tra.');
  await page.screenshot({path:path.join(evidence,'overlay-brief-320.png'),omitBackground:true});
  await page.getByRole('button',{name:'Chi tiết',exact:true}).click();
  await page.waitForFunction(expected => document.querySelector('.note-body')?.innerText === expected, full, {timeout:2000});
  assert.equal(await page.locator('.note-body').innerText(),full);
  const box=await page.locator('.skydive-note').boundingBox();
  assert.ok(box.x>=0 && box.x+box.width<=320 && box.y>=0 && box.y+box.height<=240,'Note must fit viewport');
  assert.equal(await page.locator('.note-content').evaluate((el)=>el.scrollHeight>el.clientHeight),true,'Long full text remains scrollable');
  await page.locator('.note-content').evaluate(el=>el.scrollTop=el.scrollHeight);
  await page.screenshot({path:path.join(evidence,'overlay-details-320.png'),omitBackground:true});
  await page.getByRole('button',{name:'Đóng ghi chú'}).click();
  await page.locator('.skydive-note').waitFor({state:'detached',timeout:1500});
  assert.equal(await page.locator('.skydive-note').count(),0);
  const explicitBrief='Chưa quan sát màn hình. Bạn muốn chỉnh trong ứng dụng nào?';
  const explicitFull=explicitBrief+' '+ 'Chi tiết vẫn phải đọc đủ. '.repeat(25)+'HẾT CHI TIẾT.';
  await show({...make('structured',explicitFull,12000),brief:explicitBrief});
  assert.equal(await page.locator('.note-body').innerText(),explicitBrief,'Explicit brief must not absorb the first detail sentence');
  await page.getByRole('button',{name:'Chi tiết',exact:true}).click();
  await page.waitForFunction(expected => document.querySelector('.note-body')?.innerText === expected, explicitFull, {timeout:2000});
  assert.equal(await page.locator('.note-body').innerText(),explicitFull,'Structured brief must preserve all details');
  await page.getByRole('button',{name:'Đóng ghi chú'}).click();
  const code='Hàm kiểm tra số chẵn:\n\n```python\ndef la_so_chan(n):\n    return n % 2 == 0\n```\n{"ok": true}';
  await show(make('fenced-code',code,1200));
  await page.getByRole('button',{name:'Chi tiết',exact:true}).click();
  await page.mouse.move(0,0);
  await page.waitForTimeout(1500);
  assert.equal(await page.locator('.note-body').innerText(),code,'Details must retain code/newlines past expiry');
  await page.getByRole('button',{name:'Sao chép nội dung',exact:true}).click();
  assert.equal(await page.evaluate(()=>window.__copiedNote),code,'Copy must retain full code');
  await page.screenshot({path:path.join(evidence,'overlay-code-details.png'),omitBackground:true});
  await page.getByRole('button',{name:'Đóng ghi chú'}).click();
  assert.ok(requests.some(r=>r.path==='/_desktop/overlay/clear' && r.method==='POST'),'Native overlay must receive clear');
  assert.ok(requests.some(r=>r.path==='/_desktop/overlay/regions' && r.method==='POST'),'Native click-through regions must update');
  assert.deepEqual(errors,[]);
  assert.deepEqual(blocked,[]);
  const report={status:'PASS',checks:11,fixtureOnly:true,nativeHwndVerified:false,externalRequests:0,pageErrors:errors,desktopRequests:requests};
  fs.writeFileSync(path.join(evidence,'overlay-browser-result.json'),JSON.stringify(report,null,2));
  console.log(JSON.stringify(report));
 } finally { await browser.close(); }
})().catch((e)=>{console.error(e);process.exitCode=1;});
