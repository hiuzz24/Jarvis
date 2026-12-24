import test from 'node:test';
import assert from 'node:assert/strict';
import {rememberVideo, autoTarget, probeVideo, sameTarget} from '../scripts/nexa-browser/target.mjs';

const chosen={id:1,host:'cinema.invalid',digest:Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode('https://cinema.invalid/watch')))).join('.')};
const tab=(id,url='https://cinema.invalid/watch')=>({id,windowId:id,active:true,url});
function fixture(tabs,videoTabs=[chosen]){
  const calls=[];
  const data={chosen:videoTabs.length?chosen:null,videoTabs};
  const api={permissions:{contains:async()=>true},storage:{session:{get:async()=>data,set:async obj=>Object.assign(data,obj)}},
    tabs:{query:async()=>tabs,get:async id=>tabs.find(t=>t.id===id)},scripting:{
    async executeScript({target}){calls.push(target.tabId);return [{documentId:'doc'+target.tabId,result:{playing:true,key:'v1'}}]}
  }};
  return {api,calls};
}
test('only exact granted HTTPS hosts, visible active tabs and video actions',async()=>{
  for(const t of [tab(1,'https://cinema.invalid/other'),{...tab(1),incognito:true},{...tab(1),pendingUrl:'x'}]){
    const f=fixture([t]);assert.equal(await autoTarget(f.api,'pause'),undefined);
    assert.equal(await rememberVideo(f.api,chosen,true),false);
  }
  const {api,calls}=fixture([tab(1),tab(2,'https://cinema.invalid.evil.test/'),{...tab(3),incognito:true},{...tab(4),pendingUrl:'x'},{...tab(5),active:false},tab(6,'https://cinema.invalid:777/')]);
  assert.equal((await autoTarget(api,'pause')).id,1);
  assert.equal(await autoTarget(api,'read'),undefined);
  assert.equal(await autoTarget(api,'resume'),undefined);
  assert.deepEqual(calls,[1,1]); // pause and resume probe the same approved document
  const f=fixture([tab(1)],[]);
  assert.equal(await autoTarget(f.api,'pause'),undefined);
  (await f.api.storage.session.get()).chosen=chosen;
  assert.ok(await rememberVideo(f.api,chosen,true));assert.equal((await autoTarget(f.api,'pause')).id,1);
  await rememberVideo(f.api,chosen,false);
  (await f.api.storage.session.get()).chosen=null;
  assert.equal(await autoTarget(f.api,'pause'),undefined);
});
test('background adjustments require a playing approved player, never a passive tab', async()=>{
  const bg={...tab(1),active:false};
  const f=fixture([bg]);
  for(const name of ['seek_forward','seek_back_30','speed_up','quieter','captions']){
    assert.equal((await autoTarget(f.api,name))?.id,1,name);
  }
  for(const name of ['pip','fullscreen','next_video','read'])assert.equal(await autoTarget(f.api,name),undefined);
  f.api.scripting.executeScript=async()=>[{documentId:'d',result:{key:'x',playing:false,resumable:true}}];
  assert.equal(await autoTarget(f.api,'seek_forward'),undefined);
  assert.equal((await autoTarget(f.api,'resume'))?.id,1);
  assert.equal(await autoTarget(f.api,'pause'),undefined);
  assert.equal(await autoTarget(fixture([bg],[]).api,'seek_forward'),undefined);
});
test('two playing targets fail closed, document and media replacement invalidate consent',async()=>{
  const {api}=fixture([tab(1),tab(2,'https://www.youtube.com/watch?v=aaaaaaaaaaa')]);
  await assert.rejects(autoTarget(api,'pause'),/ambiguous/);
  const a=await autoTarget(fixture([tab(1)]).api,'pause');
  assert.ok(sameTarget(a,{...a}));
  for(const k of ['id','url','windowId','documentId','mediaKey'])assert.ok(!sameTarget(a,{...a,[k]:'changed'}));
  assert.ok(!sameTarget(a,undefined));
});
test('probe binds a visible player and source without returning the URL',()=>{
  const url='https://cinema.invalid/watch';
  const v={controls:true,currentSrc:'blob:private',readyState:4,paused:false,checkVisibility:()=>true,
    getBoundingClientRect:()=>({width:400,height:200,right:400,bottom:200,left:0,top:0}),
    closest:()=>null,classList:{contains:()=>false}};
  Object.assign(globalThis,{location:new URL(url),document:{visibilityState:'visible',querySelectorAll:()=>[v]},innerWidth:800,innerHeight:600});
  const first=probeVideo(url);
  assert.ok(first.playing && first.key);assert.ok(!JSON.stringify(first).includes('private'));
  assert.equal(probeVideo(url).key,first.key);
  v.currentSrc='blob:changed';assert.notEqual(probeVideo(url).key,first.key);
  v.mediaKeys={};assert.equal(probeVideo(url),null);
});
