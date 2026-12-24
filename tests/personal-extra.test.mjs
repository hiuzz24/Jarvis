import test from 'node:test';
import assert from 'node:assert/strict';
import {controller} from '../scripts/nexa-browser/tabs.mjs';
import {chooseVideos,resultCommand} from '../scripts/nexa-browser/results.mjs';
import {autoTarget} from '../scripts/nexa-browser/target.mjs';
import {pageAction} from '../scripts/nexa-browser/page.mjs';

const t={id:6,active:true,url:'https://cinema.invalid/series',windowId:3,title:'Cinema'};
const future=()=>Date.now()+1200;
function setup(tabs=[t]){
  const calls=[];
  const api={permissions:{contains:async()=>true},tabs:{query:async()=>tabs,get:async id=>tabs.find(x=>x.id===id),
    create:async({url})=>{calls.push(url);return {id:1}},update:async id=>calls.push(id)},
    windows:{get:async()=>({focused:true}),update:async()=>{}},storage:{local:{get:async()=>({origins:['https://cinema.invalid']})}}};
  return {api,calls,prepare:(action,query)=>controller(api,()=>null)({action,query},'brave')};
}
test('known site prefers existing tabs, no domain guessing and no fallback after navigation',async()=>{
 const {calls,prepare}=setup();
 await (await prepare('known_site','cinema')).run(future());assert.deepEqual(calls,[6]);
 await assert.rejects(prepare('known_site','unrecognized'),/missing/);
 await assert.rejects(prepare('known_site','https://unsafe.invalid'),/denied/);
 const other=setup([]);
 await (await other.prepare('known_site','cinema')).run(future());assert.deepEqual(other.calls,['https://cinema.invalid/']);
 const rows=[t,{...t,id:7}],multi=setup(rows),cmd=await multi.prepare('known_site','cinema');
 assert.equal(cmd.choices.length,2);
 await assert.rejects(cmd.run(future()),/denied/);
 rows.pop();await assert.rejects(cmd.run(future(),1),/changed/);
});
test('internal interfaces open fixed URLs only, no history read or extra query',async()=>{
 const {calls,prepare,api}=setup();api.permissions.contains=async()=>false;
 for(const page of ['history','downloads','bookmarks','settings']){
   const cmd=await prepare('open_'+page);
   assert.equal((await cmd.run(future())).state,'sent');
   assert.equal(calls.at(-1),'brave://'+page+'/');
   await assert.rejects(prepare('open_'+page,'text'),/denied/);
 }
 await assert.rejects(prepare('open_passwords'),/denied/);
});
const items=[{id:'aaaaaaaaaaa',title:'Part 12',channel:'One'},{id:'bbbbbbbbbbb',title:'Part 1',channel:'Two'}];
test('index is not an episode, title is not a channel, random stays in the real list',()=>{
 assert.equal(chooseVideos(items,'result_index','1')[0],items[0]);
 assert.deepEqual(chooseVideos(items,'result_title','Part 1'),[items[1]]);
 assert.deepEqual(chooseVideos(items,'result_channel','One'),[items[0]]);
 assert.equal(chooseVideos(items,'result_random','',()=>.99)[0],items[1]);
 assert.throws(()=>chooseVideos(items,'result_index','3'),/missing/);
});
test('real list required, changed order halts, verify playback before success',async()=>{
 const source={...t,url:'https://www.youtube.com/results?search_query=synthetic'};
 const {api,calls}=setup([source]);
 let rows=items,playing=false;
 api.scripting={executeScript:async({func})=>[{documentId:'doc',result:func.name==='readVideos'?rows:playing}]};
 api.tabs.get=async()=>({active:true,url:calls.at(-1)});
 const cmd=await resultCommand(api,'brave','result_index','2');
 rows=items.slice().reverse();await assert.rejects(cmd.run(future()),/changed/);assert.equal(calls.length,0);
 rows=items;playing=true;assert.equal((await cmd.run(future())).state,'verified');
 assert.equal(calls[0],'https://www.youtube.com/watch?v=bbbbbbbbbbb');
 api.permissions.contains=async()=>false;await assert.rejects(cmd.run(future()),/denied/);
});
test('background targets require host grant, paused evidence and user choice when tied',async()=>{
 const rows=[1,2].map(id=>({...t,id,url:'https://www.youtube.com/watch?v=aaaaaaaaaaa',active:false}));
 const {api}=setup(rows);api.storage.session={get:async()=>({})};
 api.scripting={executeScript:async()=>[{documentId:'d',result:{playing:true,key:'identity'}}]};
 assert.equal((await autoTarget(api,'pause',true)).length,2);
 assert.equal(await autoTarget(api,'resume'),undefined);
 api.permissions.contains=async()=>false;assert.equal(await autoTarget(api,'pause'),undefined);
});
test('30 second seek on recognized custom video, block ads and replaced streams',async()=>{
 const v={currentTime:10,duration:80,currentSrc:'blob:demo',isConnected:true,readyState:4,classList:{contains:()=>false},
   closest:q=>q.startsWith('.video-js')?{}:null,checkVisibility:()=>true,
   getBoundingClientRect:()=>({width:400,height:200,right:400,bottom:200,left:0,top:0})};
 Object.assign(globalThis,{document:{visibilityState:'visible',querySelectorAll:()=>[v]},location:new URL(t.url),innerHeight:800,innerWidth:800,
   __nexaMediaKeys:new WeakMap([[v,{key:'bind',src:v.currentSrc}]])});
 const run=async()=>pageAction('seek_forward_30','',t.url,future(),'bind');
 assert.equal((await run()).state,'verified');assert.equal(v.currentTime,40);
 v.closest=()=>({});assert.equal((await run()).state,'unavailable');
 v.currentSrc='new';assert.equal((await run()).state,'changed');assert.equal(v.currentTime,40);
});
