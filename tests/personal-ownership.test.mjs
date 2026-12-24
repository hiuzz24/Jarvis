import test from 'node:test';
import assert from 'node:assert/strict';
import {createOwnership, ownershipTestProfile, safeNavigationUrl} from '../scripts/nexa-browser/ownership.mjs';
const until=()=>Date.now()+2000;
function fixture(){
  let next=1;
  const rows=new Map(),calls=[],events={};
  const event=name=>({addListener:fn=>{events[name]=fn}});
  const api={permissions:{contains:async()=>true,onRemoved:event('permission')},
    tabs:{onRemoved:event('removed'),onUpdated:event('updated'),onReplaced:event('replaced'),onDetached:event('detached'),onAttached:event('attached'),
      get:async id=>rows.get(id),query:async()=>[...rows.values()],
      create:async args=>{calls.push(['create',args]);const tab={id:next++,windowId:9,url:args.url,active:true,doc:'d'+next};rows.set(tab.id,tab);return {...tab};},
      update:async(id,args)=>{calls.push(['update',id,args]);const t=rows.get(id);Object.assign(t,args,{doc:t.doc+'n'});events.updated?.(id,{url:t.url,status:'complete'},t);return {...t};}},
    scripting:{executeScript:async({target,args})=>{const t=rows.get(target.tabId);return t&&(!target.documentIds||target.documentIds.includes(t.doc))?[{frameId:0,documentId:t.doc,result:t.url===args[0]}]:[];}}};
  const owner=createOwnership(api,{family:'brave',profileSessionId:'test-profile-1'});
  const grant=async(url='https://www.youtube.com/')=>{const t=await api.tabs.create({url});return owner.grant(t,{rights:['navigate','results','media'],origins:['https://www.youtube.com']});};
  return {api,owner,rows,calls,events,grant};
}
test('ownership feature gate is off unless a dedicated test profile opts in',async()=>{
  for(const value of [undefined,{}, {enabled:true},{enabled:true,profileSessionId:'x',testProfile:false}])assert.equal(await ownershipTestProfile({storage:{local:{get:async()=>({tabOwnershipTestProfile:value})}}}),null);
  assert.equal((await ownershipTestProfile({storage:{local:{get:async()=>({tabOwnershipTestProfile:{enabled:true,testProfile:true,profileSessionId:'test-profile-1'}})}}})).profileSessionId,'test-profile-1');
});
test('navigate creates once only when allowed, then updates same owned tab and callback replays are inert',async()=>{
  const {owner,calls}=fixture();
  await assert.rejects(owner.navigate('https://www.youtube.com/',{until:until(),requestId:'initial'}),/missing/);
  const a=await owner.navigate('https://www.youtube.com/',{until:until(),allowCreate:true,requestId:'create'});
  const opts={until:until(),requestId:'search',target:a};
  const [b,c]=await Promise.all([owner.navigate('https://www.youtube.com/results?search_query=Nh%E1%BA%A1c%20%22Hu%E1%BA%BF%22',opts),owner.navigate('https://www.youtube.com/results?search_query=Nh%E1%BA%A1c%20%22Hu%E1%BA%BF%22',opts)]);
  assert.equal(b.id,a.id);assert.equal(c.id,a.id);assert.equal(calls.filter(c=>c[0]==='create').length,1);assert.equal(calls.filter(c=>c[0]==='update').length,1);
  await assert.rejects(owner.navigate('https://www.youtube.com/',{...opts,requestId:'search'}),/denied/);
});
test('unowned personal tabs, cross-profile refs, multiple owned windows and expired grants fail closed',async()=>{
  const {owner,api,grant,calls}=fixture();
  const personal=await api.tabs.create({url:'https://www.youtube.com/'});
  await assert.rejects(owner.navigate('https://www.youtube.com/',{until:until(),target:personal}),/denied/);
  const a=await grant();
  const other=createOwnership(api,{family:'brave',profileSessionId:'test-profile-2'});
  await assert.rejects(other.validate(a,'navigate'),/denied/);
  await grant();await assert.rejects(owner.resolve('results'),/ambiguous/);
  assert.equal(calls.filter(c=>c[0]==='update').length,0);
  await assert.rejects(owner.navigate('https://www.youtube.com/',{until:0,target:a}),/changed/);
});
test('document reload, URL/redirect change, close, permission removal and disconnect invalidate rights',async()=>{
  for(const cause of ['document','url','close','permission','disconnect']){
    const {owner,rows,events,grant}=fixture();const a=await grant();
    const invalid=[];owner.onInvalidate(e=>invalid.push(e));
    if(cause==='document')rows.get(a.id).doc='replacement';
    if(cause==='url'){rows.get(a.id).url='https://www.youtube.com/watch?v=aaaaaaaaaaa';events.updated(a.id,{url:rows.get(a.id).url},rows.get(a.id));}
    if(cause==='close')events.removed(a.id);
    if(cause==='permission')events.permission({origins:['https://www.youtube.com/*']});
    if(cause==='disconnect')owner.clear('disconnect');
    await assert.rejects(owner.validate(a,'media'),/changed|denied/);assert.ok(invalid.length,cause);
  }
});
test('navigation only accepts bounded public safe targets and no stale permission after restart',async()=>{
  for(const url of ['http://www.youtube.com/','https://localhost/','https://127.0.0.1/','https://user:password@www.youtube.com/','https://www.youtube.com/logout','https://www.youtube.com/watch?v=x','https://www.youtube.com/results?search_query=a&token=secret'])assert.equal(safeNavigationUrl(url),null,url);
  const {owner,api,grant}=fixture();await grant();assert.equal(await createOwnership(api,{family:'brave',profileSessionId:'test-profile-1'}).resolve('media'),undefined);
  assert.equal(safeNavigationUrl('https://www.youtube.com/results?search_query=nh%E1%BA%A1c').searchParams.get('search_query'),'nhạc');
});

test('request-cap rejection never enqueues a browser mutation',async()=>{
  const {owner,calls}=fixture();
  for(let i=0;i<128;i++)await owner.navigate('https://www.youtube.com/',{until:until(),allowCreate:true,requestId:'id-'+i});
  const count=calls.length;
  await assert.rejects(owner.navigate('https://www.youtube.com/results?search_query=overflow',{until:until(),requestId:'overflow'}),/denied/);
  await new Promise(r=>setTimeout(r,10));assert.equal(calls.length,count);
});
test('navigation redirects and window moves cannot retain a grant',async()=>{
  for(const change of ['redirect','window']){
    const {owner,api,rows,events,grant}=fixture();const a=await grant();
    api.tabs.update=async id=>{const t=rows.get(id);if(change==='redirect')t.url='https://example.invalid/';else {t.windowId++;t.url='https://www.youtube.com/watch?v=aaaaaaaaaaa';}events.updated(id,{url:t.url},t);return {...t};};
    await assert.rejects(owner.navigate('https://www.youtube.com/watch?v=aaaaaaaaaaa',{until:until(),target:a}),/changed/);
    await assert.rejects(owner.validate(a,'media'),/denied|changed/);
  }
});
import {ownedTarget} from '../scripts/nexa-browser/target.mjs';
test('gated dispatch requires player evidence and never guesses a tab for unrelated commands',async()=>{
  const {owner,api,grant}=fixture();await grant();
  api.storage={session:{get:async()=>({})}};
  for(const action of ['pause','seek_forward','back','close','read','pin'])assert.equal(await ownedTarget(api,action,owner),undefined,action);
  await assert.rejects(ownedTarget(api,'resume',owner),/missing/);
  assert.equal((await ownedTarget(api,'navigate',owner)).id,1);
});

test('moving an owned tab between windows revokes its profile-local binding',async()=>{
 for(const event of ['detached','attached']){
  const {owner,grant,events}=fixture(),tab=await grant();events[event](tab.id,{newWindowId:99});
  await assert.rejects(owner.validate(tab,'navigate'),/denied/);
 }
});
