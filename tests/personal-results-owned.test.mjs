import test from 'node:test';
import assert from 'node:assert/strict';
import {resultCommand,chooseVideos} from '../scripts/nexa-browser/results.mjs';
const rows=[{id:'aaaaaaaaaaa',title:'Tập 12 — “Đường về”',channel:'Kênh Một'},{id:'bbbbbbbbbbb',title:'Tập 1 — “Đường về”',channel:'Kênh Hai'}];
function fixture(){
 const tab={id:6,windowId:4,documentId:'search-doc',active:true,url:'https://www.youtube.com/results?search_query='+encodeURIComponent('“Đường về” Tập 1')};
 const calls=[];let live=structuredClone(rows),denied=false,doc='search-doc';const listeners=[];
 const api={permissions:{contains:async()=>!denied},tabs:{query:async()=>[tab],get:async()=>({...tab}),create:async()=>{calls.push('create');return {...tab,id:99}}},
  scripting:{executeScript:async({func})=>[{documentId:doc,result:func.name==='readVideos'?live:true}]}};
 const ownership={resolve:async()=>({...tab}),validate:async t=>{if(denied)throw Error('denied');if(t.documentId!==tab.documentId||t.url!==tab.url)throw Error('changed');return {...tab}},
  onInvalidate:fn=>listeners.push(fn),navigate:async(url,opts)=>{calls.push({url,opts});Object.assign(tab,{url,documentId:'watch-doc'});doc='watch-doc';return {...tab}}};
 return {api,ownership,tab,calls,setRows:v=>live=v,deny:()=>denied=true,changeDoc:()=>{doc='reloaded';tab.documentId=doc},invalidate:()=>listeners.forEach(fn=>fn({tabId:tab.id,reason:'revoked'}))};
}
test('owned result selection navigates the source tab and repeated callback does not mutate twice',async()=>{
 const f=fixture(),cmd=await resultCommand(f.api,'brave','result_index','2',f.ownership);
 assert.equal((await cmd.run(Date.now()+2000)).state,'verified');
 assert.equal(f.calls.length,1);assert.equal(f.calls[0].opts.allowCreate,false);assert.equal(f.calls[0].opts.target.id,6);
 assert.equal(f.calls[0].url,'https://www.youtube.com/watch?v=bbbbbbbbbbb');
 await assert.rejects(cmd.run(Date.now()+2000),/changed/);assert.equal(f.calls.length,1);
});
test('ownership denial, new document, changed ordering, and revocation fail before navigation',async()=>{
 for(const change of [f=>f.deny(),f=>f.changeDoc(),f=>f.setRows(rows.toReversed()),f=>f.invalidate()]){
  const f=fixture(),cmd=await resultCommand(f.api,'brave','result_index','1',f.ownership);change(f);
  await assert.rejects(cmd.run(Date.now()+2000),/denied|changed/);assert.deepEqual(f.calls,[]);
 }
});
test('ordinal, episode, Unicode and ambiguous channel remain distinct',()=>{
 assert.equal(chooseVideos(rows,'result_index','1')[0].id,'aaaaaaaaaaa');
 assert.equal(chooseVideos(rows,'result_title','Tập 1')[0].id,'bbbbbbbbbbb');
 assert.equal(chooseVideos(rows,'result_title','Đường về').length,2);
 assert.throws(()=>chooseVideos(rows,'resume',''),/missing/);
});
test('owned source document ID must match extension DOM evidence',async()=>{
 const f=fixture();f.api.scripting.executeScript=async()=>[{documentId:'other-doc',result:rows}];
 await assert.rejects(resultCommand(f.api,'brave','result_index','1',f.ownership),/changed/);assert.deepEqual(f.calls,[]);
});
import {createOwnership} from '../scripts/nexa-browser/ownership.mjs';
function integrated(){
 const listeners=[];let doc=1,permitted=true;
 const tab={id:6,windowId:4,active:true,status:'complete',url:'https://www.youtube.com/results?search_query='+encodeURIComponent('“Đường về” Tập 1')};
 const calls=[],videos=[...rows,{id:'ccccccccccc',title:'Tập 3',channel:'Kênh Ba'}];
 const event={addListener:fn=>listeners.push(fn),removeListener:()=>{}};
 const api={permissions:{contains:async()=>permitted,onRemoved:{addListener:()=>{},removeListener:()=>{}}},tabs:{
  get:async()=>({...tab}),query:async()=>[{...tab}],onUpdated:event,onRemoved:{addListener:()=>{},removeListener:()=>{}},
  create:async()=>{throw Error('unexpected tab creation')},update:async(id,change)=>{assert.equal(id,6);calls.push(change.url);Object.assign(tab,change);doc++;for(const fn of listeners)fn(6,{url:tab.url},tab);return {...tab}}},
  scripting:{executeScript:async({func,target})=>{const documentId='doc-'+doc;if(target.documentIds&&target.documentIds[0]!==documentId)throw Error('stale document');return [{frameId:0,documentId,result:func.name==='readVideos'?videos:true}]}}};
 const ownership=createOwnership(api,{family:'brave',profileSessionId:'test-profile',sessionId:'test-session'});
 return {tab,api,ownership,calls,changeDoc:()=>doc++,deny:()=>permitted=false};
}
test('actual registry keeps first then third on one tab across navigation and rebound invalidations',async()=>{
 const f=integrated();await f.ownership.grant(f.tab);
 const first=await resultCommand(f.api,'brave','result_index','1',f.ownership);
 assert.equal((await first.run(Date.now()+2000)).state,'verified');
 const third=await resultCommand(f.api,'brave','result_index','3',f.ownership);
 assert.equal((await third.run(Date.now()+2000)).state,'verified');
 assert.deepEqual(f.calls,['https://www.youtube.com/watch?v=aaaaaaaaaaa','https://www.youtube.com/watch?v=ccccccccccc']);
 f.ownership.dispose();
});
test('actual registry rejects first-to-third follow-up with missing grants or changed watch document',async()=>{
 for(const change of [f=>f.ownership.clear('disconnect'),f=>f.changeDoc(),f=>f.deny()]){
  const f=integrated();await f.ownership.grant(f.tab);await (await resultCommand(f.api,'brave','result_index','1',f.ownership)).run(Date.now()+2000);change(f);
  await assert.rejects(resultCommand(f.api,'brave','result_index','3',f.ownership),/missing|denied|changed/);assert.equal(f.calls.length,1);f.ownership.dispose();
 }
});
test('actual registry cannot reuse expired verified list even when ownership grant is current',async()=>{
 const f=integrated();await f.ownership.grant(f.tab);await (await resultCommand(f.api,'brave','result_index','1',f.ownership)).run(Date.now()+2000);
 const realNow=Date.now,start=realNow();Date.now=()=>start+120001;
 try{await assert.rejects(resultCommand(f.api,'brave','result_index','3',f.ownership),/missing/);assert.equal(f.calls.length,1);}
 finally{Date.now=realNow;f.ownership.dispose();}
});
import {controller} from '../scripts/nexa-browser/tabs.mjs';
import {autoTarget} from '../scripts/nexa-browser/target.mjs';
test('real controller/registry chain opens, searches, selects first then third, seeks, pauses and resumes one tab',async()=>{
 const f=integrated();let selected,created=0,paused=false,position=10;const media=[];
 f.api.storage={session:{get:async()=>({})}};
 f.api.tabs.create=async({url})=>{created++;f.tab.url=url;return {...f.tab}};
 const execute=f.api.scripting.executeScript;
 f.api.scripting.executeScript=async request=>{
  const response=await execute(request);
  if(request.func.name==='probeVideo')response[0].result={key:'current-stream',playing:!paused,resumable:paused&&position>0};
  if(request.func.name==='pageAction'){
   const action=request.args[0];media.push(action);
   if(action==='pause')paused=true;if(action==='resume')paused=false;if(action==='seek_forward_30')position+=30;
   response[0].result={state:'verified'};
  }
  return response;
 };
 const prepare=controller(f.api,()=>selected,f.ownership);
 assert.equal((await (await prepare({action:'navigate',url:'https://www.youtube.com/',allowCreate:true,requestId:'open'},'brave')).run(Date.now()+2000)).state,'sent');
 selected=await f.ownership.resolve('navigate');
 const query='“Đường về” Tập 1';
 await (await prepare({action:'navigate',url:'https://www.youtube.com/results?search_query='+encodeURIComponent(query),requestId:'search'},'brave')).run(Date.now()+2000);
 assert.equal(new URL(f.tab.url).searchParams.get('search_query'),query);
 for(const index of ['1','3'])assert.equal((await (await prepare({action:'result_index',query:index},'brave')).run(Date.now()+2000)).state,'verified');
 for(const action of ['seek_forward_30','pause','resume']){
  selected=await autoTarget(f.api,action,false,f.ownership);
  assert.equal((await (await prepare({action},'brave')).run(Date.now()+2000)).state,'verified');
 }
 assert.equal(created,1);assert.equal(position,40);assert.equal(paused,false);
 assert.deepEqual(media,['seek_forward_30','pause','resume']);
 assert.equal(f.calls.length,3);assert.equal(f.tab.id,6);
 assert.equal(f.tab.url,'https://www.youtube.com/watch?v=ccccccccccc');f.ownership.dispose();
});
test('owned result transport refuses resume without any navigation',async()=>{
 const f=fixture();await assert.rejects(resultCommand(f.api,'brave','resume','',f.ownership),/denied/);assert.deepEqual(f.calls,[]);
});
test('concurrent callbacks on one result command dispatch one navigation only',async()=>{
 const f=fixture(),cmd=await resultCommand(f.api,'brave','result_index','1',f.ownership);
 const settled=await Promise.allSettled([cmd.run(Date.now()+2000),cmd.run(Date.now()+2000)]);
 assert.equal(f.calls.length,1);assert.equal(settled.filter(r=>r.status==='fulfilled').length,1);
});
