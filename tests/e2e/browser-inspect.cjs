const {chromium}=require('playwright-core'),assert=require('node:assert/strict');
const load=name=>import(require('node:url').pathToFileURL(require('node:path').resolve('scripts/nexa-browser/'+name+'.mjs')).href);
(async()=>{
 const {inspectControls}=await load('inspect'),{pageAction}=await load('page');
 const browser=await chromium.launch({headless:true,...(process.argv[2]?{executablePath:process.argv[2]}:{channel:'msedge'}),args:['--disable-background-networking']});
 try{
  const page=await browser.newPage();
  const url='https://fixture.invalid/';
  await page.route('**/*',r=>r.request().url()===url?r.fulfill({contentType:'text/html',body:`
  <button hidden>Hidden</button><a href="/private">test@example.invalid</a>
  <form><input type=password><button>Login</button></form><input type=search value=private>
  <div style="height:1800px"></div><button onclick="window.clicked=true">Target</button>
  <iframe srcdoc="<button>Frame</button>"></iframe>`}):r.abort());
  await page.goto(url);
  const scan=(i=null,s='')=>page.evaluate('('+inspectControls.toString()+')(...'+JSON.stringify([url,i,s])+')');
  const rows=await scan();assert.equal(rows.length,3);
  assert.ok(!/private|example|Login|Hidden|Frame/.test(JSON.stringify(rows)));
  const signature=JSON.stringify([rows[2].kind,rows[2].name,rows[2].zone,rows[2].next,rows[2].key]);
  assert.equal(await scan(2,'different'),null);
  assert.equal(await scan(2,signature),true);
  assert.ok(await page.evaluate(()=>scrollY>0&&!window.clicked));
  const run=a=>page.evaluate('('+pageAction.toString()+')('+JSON.stringify(a)+',"",location.href,Date.now()+1200)');
  assert.equal((await run('scroll_up')).state,'verified');
  await page.evaluate(()=>window.scrollTo(0,0));
  assert.equal((await run('scroll_up')).state,'unavailable');
  await page.setContent('<a rel="next" href="/2" style="position:fixed;left:48%;top:48%">Episode</a><a rel="next" href="https://other.invalid/">Other</a><a rel="next" href="/file" download>File</a>');
  const links=await scan();
  assert.equal(links.filter(x=>x.next).length,1);assert.equal(links[0].zone,5);
  assert.equal(await scan(0,JSON.stringify(['Liên kết','Episode',5,true,links[0].key])),true);
  assert.equal(page.url(),url);
  await page.evaluate(()=>document.querySelector('a').href='/different');
  assert.equal(await scan(0,JSON.stringify(['Liên kết','Episode',5,true,links[0].key])),null);
  await page.evaluate(()=>{const a=document.querySelector('a');a.href='/2';a.replaceWith(a.cloneNode(true))});
  assert.equal(await scan(0,JSON.stringify(['Liên kết','Episode',5,true,links[0].key])),null);
  await page.evaluate(()=>document.querySelector('a').rel='prev');
  assert.equal(await scan(0,JSON.stringify(['Liên kết','Episode',5,true,links[0].key])),null);
  await page.setContent('<div itemprop="episode"><a href="/one">01</a><a href="/two">02</a><a rel="sponsored" href="/ad">Ad</a><a href="https://other.invalid/three">03</a></div>');
  assert.deepEqual((await scan()).filter(r=>r.kind==='Tập phim').map(r=>r.name),['01','02']);
  const {readVideos}=await load('results');
  const search='https://www.youtube.com/results?search_query=test';
  await page.unroute('**/*');
  await page.route('**/*',r=>r.request().url()===search?r.fulfill({contentType:'text/html',body:
    '<ytd-search><ytd-video-renderer><a id="video-title" href="/watch?v=AAAAAAAAAAA">A</a></ytd-video-renderer><ytd-ad-slot-renderer><ytd-video-renderer><a id="video-title" href="/watch?v=BBBBBBBBBBB">Ad</a></ytd-video-renderer></ytd-ad-slot-renderer></ytd-search>'}):r.abort());
  await page.goto(search);
  assert.deepEqual(await page.evaluate(readVideos,search),[{id:'AAAAAAAAAAA',title:'A',channel:''}]);
  console.log('PASS episode markers, YouTube result extraction, sponsored links excluded');
  console.log('PASS Vision center, next link only, no navigation, stale link blocked');
  console.log('PASS private fields omitted, target highlighted, no click, scroll direction and boundary');
 }finally{await browser.close()}
})().catch(e=>{console.error(e.message.slice(0,150));process.exitCode=1});
