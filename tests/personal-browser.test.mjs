import test from 'node:test';
import assert from 'node:assert/strict';
import {controller,commands} from '../scripts/nexa-browser/tabs.mjs';
import {pageAction} from '../scripts/nexa-browser/page.mjs';
import fs from 'node:fs';

const now=()=>Date.now()+1200;
function fixture(){
  const tab={id:1,title:'Lesson',url:'https://www.youtube.com/watch?v=aaaaabbbbb1',windowId:5,active:true};
  const calls=[];
  const api={permissions:{contains:async()=>true},tabs:{query:async()=>[tab],get:async()=>({...tab}),
    remove:async id=>calls.push(id),update:async id=>calls.push(id),create:async args=>calls.push(args)},
    scripting:{executeScript:async args=>{calls.push(args);return [{result:{state:'verified'}}]}}};
  return {tab,calls,api,prepare:controller(api,()=>({...tab}))};
}
test('extension action list exactly matches migrations through V30 and no arbitrary commands',async()=>{
  const sql=fs.readFileSync(new URL('../jarvis-server/src/main/resources/db/migration/V26__personal_browser.sql',import.meta.url),'utf8');
  const def=JSON.parse(sql.match(/'(\{"type":"object".*?\})'/)[1]);
  const migration=fs.readFileSync(new URL('../jarvis-server/src/main/resources/db/migration/V29__focus_playing_tab.sql',import.meta.url),'utf8');
  const added=JSON.parse(migration.match(/'(\[.*?\])'::jsonb/)[1]);
  const extra=fs.readFileSync(new URL('../jarvis-server/src/main/resources/db/migration/V30__personal_tab_actions.sql',import.meta.url),'utf8');
  assert.deepEqual([...def.properties.action.enum,...added,...JSON.parse(extra.match(/'(\[.*?\])'::jsonb/)[1])],commands);
  for(const action of ['click','type','eval','download','login','comment','quality','shell','history','cookie']){
    await assert.rejects(fixture().prepare({action}),/denied/);
  }
});
test('no blind command after navigation, switch, closure or approval timeout',async()=>{
  for(const change of ['url','active','closed','expired']){
    const {tab,calls,prepare,api}=fixture();
    const job=await prepare({action:'pause'},'brave');
    if(change==='url')tab.url+='2';
    if(change==='active')tab.active=false;
    if(change==='closed')api.tabs.get=async()=>undefined;
    await assert.rejects(job.run(change==='expired'?0:now()),/changed/);
    assert.equal(calls.length,0);
  }
});
test('named actions require permission, unique match, recheck title and non-private tab',async()=>{
  const {tab,calls,api,prepare}=fixture();
  const args={action:'close',query:'lesson'};
  const job=await prepare(args);
  tab.title='Lesson 2';
  await assert.rejects(job.run(now()),/changed/);
  api.tabs.query=async()=>[tab,{...tab,id:2}];
  await assert.rejects(prepare(args),/ambiguous/);
  tab.incognito=true;
  await assert.rejects(prepare(args),/missing/);
  api.permissions.contains=async()=>false;
  await assert.rejects(prepare(args),/denied/);
  assert.deepEqual(calls,[]);
});
test('current personal tab is addressed only by its browser supplied id',async()=>{
  const {calls,prepare}=fixture();
  assert.equal((await (await prepare({action:'pause'})).run(now())).state,'verified');
  assert.deepEqual(calls[0].target,{tabId:1,frameIds:[0]});
});
test('navigation while reading back the result cancels confirmation',async()=>{
  const {tab,api,prepare}=fixture();
  const job=await prepare({action:'seek_back'});
  api.scripting.executeScript=async()=>{tab.url+='&changed';return [{result:{state:'verified'}}];};
  await assert.rejects(job.run(now()),/changed/);
});
test('YouTube pause is idempotent and refuses an ad or another site',async()=>{
  let pauses=0;
  const video={paused:false,currentTime:30,isConnected:true,pause(){pauses++;this.paused=true;}};
  let ad=false;
  const player={classList:{contains:()=>ad},querySelectorAll:()=>[video]};
  const url=fixture().tab.url;
  globalThis.location=new URL(url);
  globalThis.document={visibilityState:'visible',querySelector:()=>player};
  try{
    for(let i=0;i<2;i++)assert.equal((await pageAction('pause','',url,now())).state,'verified');
    assert.equal(pauses,1);
    ad=true;assert.equal((await pageAction('pause','',url,now())).state,'missing');
    globalThis.location=new URL('https://www.youtube.com.example.com/watch?v=aaaaabbbbb1');
    assert.equal((await pageAction('pause','',location.href,now())).state,'missing');
  }finally{delete globalThis.location;delete globalThis.document;}
});
test('permission revocation and new duplicate after approval prevent close',async()=>{
  for(const change of ['revoke','duplicate']){
    const {api,tab,prepare,calls}=fixture();
    const job=await prepare({action:'close',query:'Lesson'},'brave');
    if(change==='revoke')api.permissions.contains=async()=>false;
    else api.tabs.query=async()=>[tab,{...tab,id:9}];
    await assert.rejects(job.run(now()),/denied|ambiguous/);
    assert.deepEqual(calls,[]);
  }
});
test('restore is limited to the last extension close and strips YouTube tracking',async()=>{
  const {prepare,tab,calls}=fixture();
  tab.url+='&tracking=ignored';
  await (await prepare({action:'close',query:'Lesson'},'brave')).run(now());
  await (await prepare({action:'restore'},'brave')).run(now());
  assert.equal(calls[1].url,tab.url.split('&')[0]);
  await assert.rejects((await prepare({action:'restore'},'brave')).run(now()),/missing/);
});

test('named focus requires one matching tab and permission',async()=>{
  for(const [mode,error] of [['deny',/denied/],['none',/missing/],['many',/ambiguous/]]){
    const {api,tab,prepare,calls}=fixture();
    api.permissions.contains=async()=>mode!=='deny';
    api.tabs.query=async()=>mode==='none'?[]:[tab,{...tab,id:2}];
    await assert.rejects(prepare({action:'focus',query:'Lesson'},'brave'),error);
    assert.deepEqual(calls,[]);
  }
});
for(const mode of ['ok','inactive','changed','revoked','disconnected','unfocused','lateSwitch']){
  test('named focus verifies target through window activation: '+mode,async()=>{
    const {api,tab,prepare}=fixture();
    tab.active=false;
    let raised=0;
    api.tabs.update=async()=>{
      tab.active=mode!=='inactive';
      if(mode==='changed')tab.title='Other';
      if(mode==='revoked')api.permissions.contains=async()=>false;
      if(mode==='disconnected')api.tabs.get=async()=>{throw Error('disconnected')};
    };
    api.windows={update:async()=>{raised++;if(mode==='lateSwitch')tab.title='Other'},
      get:async()=>({focused:mode!=='unfocused'})};
    const cmd=await prepare({action:'focus',query:'Lesson'},'brave');
    const run=cmd.run(Date.now()+2000);
    if(mode==='ok')assert.deepEqual(await run,{state:'verified'});
    else await assert.rejects(run);
    assert.equal(raised,['ok','unfocused','lateSwitch'].includes(mode)?1:0);
  });
}