import test from 'node:test';
import assert from 'node:assert/strict';
import {controller} from '../scripts/nexa-browser/tabs.mjs';

const tab=(id,host='music.invalid')=>({id,windowId:id+2,active:false,audible:true,title:'Sample',url:'https://'+host+'/player'});
function setup(rows) {
  const calls=[];
  const api={permissions:{contains:async()=>true},tabs:{query:async()=>rows,get:async id=>rows.find(t=>t.id===id),
    update:async id=>{calls.push(id);rows.find(t=>t.id===id).active=true;}},
    windows:{update:async()=>{},get:async()=>({focused:true})}};
  return {api,calls,prepare:(action='focus_playing')=>controller(api,()=>null)({action},'brave')};
}
test('focus a background audible tab without opening a new page',async()=>{
  const {calls,prepare}=setup([tab(1),{...tab(2),incognito:true},{...tab(3),audible:false},{...tab(4),mutedInfo:{muted:true}}]);
  const cmd=await prepare();
  assert.deepEqual(await cmd.run(Date.now()+1000),{state:'verified'});
  assert.deepEqual(calls,[1]);
});
test('YouTube exact hostname only, no action without a match',async()=>{
 const f=setup([tab(1,'youtube.com.bad.invalid'),tab(2,'music.youtube.com')]);
 const cmd=await f.prepare('focus_playing_youtube');await cmd.run(Date.now()+1000);assert.deepEqual(f.calls,[2]);
 await assert.rejects(setup([tab(1)]).prepare('focus_playing_youtube'),/missing/);
});
test('choice is mandatory and stays local, never select the first automatically',async()=>{
 const f=setup([tab(1),tab(2)]);
 const cmd=await f.prepare();assert.equal(cmd.choices.length,2);
 for(const choice of [undefined,-1,'0',2])await assert.rejects(cmd.run(Date.now()+1000,choice),/denied/);
 assert.deepEqual(f.calls,[]);
 await cmd.run(Date.now()+1000,1);assert.deepEqual(f.calls,[2]);
});
test('recheck access, playback and approved target, verify window focus',async()=>{
 for(const key of ['permission','stop','navigate','more','window','timeout']){
  const t=tab(1),rows=[t],f=setup(rows),cmd=await f.prepare();
  if(key==='permission')f.api.permissions.contains=async()=>false;
  if(key==='stop')t.audible=false;
  if(key==='navigate')t.url+='2';
  if(key==='more')rows.push(tab(2));
  if(key==='window')f.api.windows.get=async()=>({focused:false});
  await assert.rejects(cmd.run(Date.now()+(key==='timeout'?-1:1000)),/denied|changed|unavailable/);
  if(key!=='window')assert.deepEqual(f.calls,[]);
 }
});
