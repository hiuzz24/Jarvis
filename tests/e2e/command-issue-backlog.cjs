// Compiled UI, synthetic account and fully intercepted API. No live AI, Owner session or tool execution.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {chromium}=require('playwright-core');
const root=path.resolve(process.env.NEXA_ISSUE_ASSETS||'jarvis-web/dist/jarvis-web/browser');
const out=path.resolve(process.env.NEXA_ISSUE_OUTPUT);assert.ok(out.toLowerCase().startsWith('d:\\jarvis\\.local\\'));
const base='http://127.0.0.1:49175',device='00000000-0000-0000-0000-000000000002',conversation='00000000-0000-0000-0000-000000000003';
const ids=['00000000-0000-0000-0000-000000000004','00000000-0000-0000-0000-000000000005','00000000-0000-0000-0000-000000000006'];
const at='2026-12-11T08:00:00Z';const original=[{id:'failure-group',category:'FAILED',code:'SEMANTIC_PROPOSAL_INVALID',diagnostic:'GOAL_BROWSER',tools:['video_control'],deviceId:device,provider:'deepseek',model:'deepseek-flash',promptDigest:'a'.repeat(64),catalogDigest:'b'.repeat(64),count:2,reviewedCount:0,firstSeen:at,lastSeen:at,requestIds:ids.slice(0,2),samples:[{id:ids[0],conversationId:conversation,command:'local-preview-fixture-not-for-export',at}]},{id:'unsupported-group',category:'UNSUPPORTED',code:'UNSPECIFIED',diagnostic:null,tools:[],deviceId:null,provider:'deepseek',model:'deepseek-flash',count:1,reviewedCount:0,firstSeen:at,lastSeen:at,requestIds:[ids[2]],samples:[]}];
let reads=0,external=0,reported=0,chatPosts=0,unexpectedMutations=0,reviewed=false,failNext=false;const writes=[];
(async()=>{const browser=await chromium.launch({executablePath:'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:true});
 try{const page=await browser.newPage({viewport:{width:1280,height:900},acceptDownloads:true,reducedMotion:'reduce'});const errors=[];page.on('pageerror',e=>errors.push(e.message));
 await page.addInitScript(()=>{window.fixtureStreams=[];window.EventSource=class extends EventTarget{constructor(){super();this.readyState=1;window.fixtureStreams.push(this);}close(){this.readyState=2;}};});
 await page.route('**/*',async route=>{const req=route.request(),u=new URL(req.url()),q=u.pathname;
  if(u.origin!==base){external++;return route.abort();}
  if(q==='/api/v1/auth/me')return route.fulfill({json:{id:'00000000-0000-0000-0000-000000000001',username:'fixture-owner'}});
  if(q==='/api/v1/setup/status')return route.fulfill({json:{configured:true}});
  if(q==='/api/v1/auth/csrf')return route.fulfill({json:{headerName:'X-CSRF-Token',token:'fixture-csrf'}});
  if(q==='/api/v1/devices')return route.fulfill({json:[{id:device,name:'Fixture device',status:'ONLINE',version:'fixture',platform:'windows',capabilities:[],permissionRevision:'1'}]});
  if(q==='/api/v1/ai/issues'&&req.method()==='GET'){reads++;if(failNext){failNext=false;return route.fulfill({status:503,json:{detail:'Fixture service unavailable'}});}const groups=reviewed&&u.searchParams.get('includeReviewed')!=='true'?[]:original.map(x=>({...x,reviewedCount:reviewed?x.count:0}));return route.fulfill({json:{generatedAt:at,days:Number(u.searchParams.get('days')),limit:1000,truncated:false,occurrenceCount:groups.reduce((n,x)=>n+x.count,0),groups}});}
  if(q==='/api/v1/ai/issues/review'){assert.equal(req.method(),'PUT');assert.equal(req.headers()['x-csrf-token'],'fixture-csrf');const body=req.postDataJSON();assert.deepEqual([...body.requestIds].sort(),[...ids].sort());writes.push(body);reviewed=body.reviewed;return route.fulfill({status:204,body:''});}
  if(q=== '/api/v1/ai/issues/'+ids[0]+'/report'){assert.equal(req.method(),'POST');assert.equal(req.headers()['x-csrf-token'],'fixture-csrf');reported++;return route.fulfill({status:204,body:''});}
  if(q==='/api/v1/conversations')return route.fulfill({json:[{id:conversation,title:'Fixture conversation',createdAt:at,updatedAt:at}]});
  if(q==='/api/v1/conversations/'+conversation+'/messages'){if(req.method()==='POST'){chatPosts++;throw Error('No chat submission permitted');}return route.fulfill({json:[{id:ids[0],provider:'deepseek',model:'deepseek-flash',status:'SUCCEEDED',errorCode:null,input:'Yêu cầu fixture',reply:'Phản hồi fixture',toolResult:null,inputTokens:1,outputTokens:1,tool:null}]});}
  if(q==='/api/v1/ai/providers/status')return route.fulfill({json:{defaultProvider:'deepseek',defaultModel:'deepseek-flash',providers:[{id:'deepseek',model:'deepseek-flash',available:true,reason:null}]}});
  if(q==='/api/v1/cloud-consents')return route.fulfill({json:[]});
  if(q==='/api/v1/speech/catalog')return route.fulfill({json:{configured:false,voices:[]}});
  if(q.startsWith('/api/')&&req.method()!=='GET'){unexpectedMutations++;return route.fulfill({status:403,body:'Unexpected fixture mutation'});}
  if(q.startsWith('/api/')||q.startsWith('/_desktop/'))return route.fulfill({json:[]});
  if(req.isNavigationRequest())return route.fulfill({path:path.join(root,'index.html'),contentType:'text/html'});
  const file=path.resolve(root,'.'+q);if(!file.startsWith(root+path.sep)||!fs.existsSync(file))return route.fulfill({status:404,body:''});
  return route.fulfill({path:file,contentType:({'.js':'text/javascript','.css':'text/css','.json':'application/json','.svg':'image/svg+xml','.woff2':'font/woff2'})[path.extname(file)]||'application/octet-stream'});
 });
 await page.goto(base+'/settings/chan-doan');const panel=page.locator('nexa-command-issue-backlog');await panel.getByText('local-preview-fixture-not-for-export',{exact:true}).waitFor({state:'attached'});
 assert.equal(await panel.locator('article.issue').count(),2);assert.equal(reads,1);
 console.log('EDGE_STEP loaded');
 await panel.screenshot({path:path.join(out,'backlog-edge.png')});
 const before=reads;await page.waitForTimeout(30_000);assert.equal(reads,before,'No idle polling or duplicated requests');const idleRequests=reads-before;console.log('EDGE_STEP idle passed');
 await panel.getByRole('button',{name:'Chọn các nhóm đang hiển thị',exact:true}).click();const downloadPromise=page.waitForEvent('download');
 await panel.getByRole('button',{name:'Xuất danh sách đã chọn (JSON)',exact:true}).click();const download=await downloadPromise;const downloadPath=path.join(out,'ui-export-fixture.json');await download.saveAs(downloadPath);
 console.log('EDGE_STEP export saved');
 const text=fs.readFileSync(downloadPath,'utf8');assert.ok(!text.includes('local-preview-fixture-not-for-export'));const exported=JSON.parse(text);assert.equal(exported.occurrenceCount,3);assert.equal(exported.groups.length,2);
 await panel.getByRole('button',{name:'Đánh dấu đã rà soát',exact:true}).click();await page.waitForFunction(()=>document.querySelectorAll('nexa-command-issue-backlog article.issue').length===0);assert.equal(writes.length,1);assert.equal(writes[0].reviewed,true);
 await panel.getByLabel('Gồm nhóm đã rà soát').check();await panel.locator('article.issue').first().waitFor();await panel.getByRole('button',{name:'Chọn các nhóm đang hiển thị',exact:true}).click();
 await panel.getByRole('button',{name:'Đưa lại vào danh sách',exact:true}).click();await page.waitForFunction(()=>document.querySelector('nexa-command-issue-backlog [role=status]')?.textContent.includes('Đã đưa'));assert.equal(writes.length,2);assert.equal(writes[1].reviewed,false);
 failNext=true;await panel.getByRole('button',{name:'Làm mới danh sách',exact:true}).click();await panel.getByRole('alert').waitFor();assert.ok((await panel.getByRole('alert').innerText()).includes('Fixture service unavailable'));
 await panel.getByRole('button',{name:'Làm mới danh sách',exact:true}).click();await panel.locator('article.issue').first().waitFor();
 console.log('EDGE_STEP review and recovery passed');
 await page.goto(base+'/');const button=page.locator('nexa-report-command-issue button').first();await button.waitFor();await button.click();await page.getByText('Đã ghi vào danh sách lỗi',{exact:true}).waitFor();assert.equal(reported,1);assert.equal(chatPosts,0);assert.equal(unexpectedMutations,0);assert.equal(external,0);assert.deepEqual(errors,[]);
 fs.writeFileSync(path.join(out,'edge-issue-metrics.json'),JSON.stringify({idleSeconds:30,idleRequests,unexpectedApiMutations:unexpectedMutations,reviewWrites:writes.length,manualReports:reported,chatPosts,externalRequests:external,pageErrors:errors,exportContainsCommand:false},null,2));
 console.log('PASS backlog, grouping, redacted export, CSRF bulk review/reopen, 30s idle, error recovery, manual report without resubmitting chat');
 }finally{await browser.close();}
})().catch(e=>{console.error(e.stack);process.exitCode=1;});
