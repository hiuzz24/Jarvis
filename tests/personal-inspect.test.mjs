import test from 'node:test';
import assert from 'node:assert/strict';
import {scanSelected} from '../scripts/nexa-browser/inspect.mjs';
import {controller} from '../scripts/nexa-browser/tabs.mjs';

test('reject a stale or private tab before scanning',async()=>{
  const tab={active:true,id:9,windowId:3,url:'https://fixture.invalid/'};
  const chosen={id:9,windowId:3,session:'S1',documentId:'doc',digest:Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(tab.url)))).join('.')};
  let calls=0;
  const api={storage:{session:{get:async()=>({chosen})}},tabs:{get:async()=>tab},
    scripting:{executeScript:async req=>{assert.deepEqual(req.target,{tabId:9,documentIds:['doc']});calls++;return [{frameId:0,documentId:'doc',result:[]}];}}};
  assert.deepEqual(await scanSelected(api,chosen),[]);
  tab.incognito=true;assert.equal(await scanSelected(api,chosen),null);
  tab.incognito=false;tab.url+='other';assert.equal(await scanSelected(api,chosen),null);
  assert.equal(calls,1);
});

test('discard inspections after a change of share, document, window or active tab',async()=>{
  for(const change of ['share','document','window','active','private','ambiguous']){
    const tab={active:true,id:9,windowId:3,url:'https://fixture.invalid/'};
    const digest=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(tab.url)))).join('.');
    const chosen={id:9,windowId:3,session:'S1',documentId:'doc',digest};
    let current=chosen;
    const api={storage:{session:{get:async()=>({chosen:current})}},tabs:{get:async()=>({...tab})},
      scripting:{executeScript:async()=>{
        if(change==='share')current={...chosen,session:'S2'};
        if(change==='window')tab.windowId++;
        if(change==='active')tab.active=false;
        if(change==='private')tab.incognito=true;
        const row={frameId:0,documentId:change==='document'?'other':'doc',result:[]};
        return change==='ambiguous'?[row,row]:[row];
      }}};
    assert.equal(await scanSelected(api,chosen),null,change);
  }
});

test('named actions require browser confirmation of the effect',async()=>{
  for(const action of ['focus','mute','unmute','pin','unpin']){
    const tab={id:7,windowId:1,title:'Lesson',url:'https://fixture.invalid/',active:false,mutedInfo:{muted:action==='unmute'},pinned:action==='unpin'};
    const api={tabs:{get:async()=>tab,query:async()=>[tab],update:async()=>{}},
      windows:{update:async()=>{},get:async()=>({focused:true})},permissions:{contains:async()=>true}};
    const prepare=controller(api,()=>tab);
    const run=async()=> (await prepare({action,query:'lesson'},'edge')).run(Date.now()+1200);
    await assert.rejects(run(),/unavailable/);
    api.tabs.update=async(id,change)=>{if('muted' in change)tab.mutedInfo.muted=change.muted;else Object.assign(tab,change);};
    assert.equal((await run()).state,'verified');
  }
});
