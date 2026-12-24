import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';

const worker=readFileSync(new URL('../scripts/nexa-browser/worker.js',import.meta.url),'utf8');
async function simulate(action,{choices,expired=false,changed=false,browser='brave'}={}){
  const session={family:'brave'},events=[];
  const ctx={active:session,chrome:{},video:new Set(['pause']),errors:new Set(['denied']),
    target:async()=>({id:1}),sameTarget:()=>!changed,
    controller:()=>async()=>({choices,run:()=>{events.push('run');return {state:'ok'};}}),
    ask:()=>{events.push('ask');return null;}};
  const execute=runInNewContext(worker.slice(worker.indexOf('const immediate='),worker.indexOf('async function run(session)'))+';execute',ctx);
  await execute(session,{args:{browser,action},id:1},msg=>{
    events.push(msg.state??msg.kind);return {until:expired?0:Date.now()+10000};
  });
  return events;
}
test('single permitted target skips duplicate confirmation only',async()=>{
  for(const action of ['pause','focus_playing','scroll_down','mute','result_index'])
    assert.deepEqual(await simulate(action,{choices:[]}),['ready','run','ok'],action);
  assert.deepEqual(await simulate('pause',{changed:true}),['ready','changed']);
  assert.deepEqual(await simulate('pause',{expired:true}),['ready']);
  assert.deepEqual(await simulate('pause',{browser:'edge'}),['ready','denied']);
});
test('local choices, disclosures and unknown operations still require interaction',async()=>{
  for(const action of ['close','read','list','translate','restore_last','unknown'])
    assert.deepEqual(await simulate(action),['ask','ready','denied']);
  assert.deepEqual(await simulate('focus_playing',{choices:['a','b']}),['ask','ready','denied']);
});

test('gated worker replays a receipt once and refuses changed duplicate job arguments',async()=>{
 const events=[],session={family:'brave',ownership:{}};
 const ctx={active:session,chrome:{},video:new Set(),errors:new Set(['denied']),target:async()=>undefined,
  controller:()=>async()=>({run:()=>{events.push('run');return {state:'sent'}}}),ask:()=>{throw Error('unexpected prompt')}};
 const execute=runInNewContext(worker.slice(worker.indexOf('const immediate='),worker.indexOf('async function run(session)'))+';execute',ctx);
 const call=msg=>{events.push(msg.state??msg.kind);return {until:Date.now()+10000}};
 const job={id:'once',args:{browser:'brave',action:'navigate',url:'https://www.youtube.com/'}};
 await execute(session,job,call);await execute(session,job,call);
 await execute(session,{...job,args:{...job.args,url:'https://www.youtube.com/results?search_query=other'}},call);
 assert.deepEqual(events,['ready','run','sent','ready','sent','ready','denied']);
 assert.equal(session.jobs.size,1);
});
test('legacy worker sessions keep dispatching past the gated replay cache bound',async()=>{
 const session={family:'brave'},events=[];
 const ctx={active:session,chrome:{},video:new Set(),errors:new Set(['denied']),target:async()=>undefined,
  controller:()=>async()=>({run:()=>{events.push('run');return {state:'sent'}}}),ask:()=>null};
 const execute=runInNewContext(worker.slice(worker.indexOf('const immediate='),worker.indexOf('async function run(session)'))+';execute',ctx);
 for(let id=0;id<130;id++)await execute(session,{id,args:{browser:'brave',action:'mute'}},()=>({until:Date.now()+10000}));
 assert.equal(events.length,130);assert.equal(session.jobs,undefined);
});
