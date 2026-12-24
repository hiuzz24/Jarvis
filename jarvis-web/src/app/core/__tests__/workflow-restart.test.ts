import test from 'node:test';
import assert from 'node:assert/strict';
import {Feedback} from '../models/advisories.ts';
import {Triggers} from '../settings/workflow-model.ts';

const store=()=>{const m=new Map<string,string>();return {getItem:(k:string)=>m.get(k)??null,setItem:(k:string,v:string)=>m.set(k,v),m};};
test('reminders survive reload without retaining commands or affecting other scopes',()=>{
  const s=store(), time=new Date(2026,11,14,9,5);
  const rows=[{id:'abc',spec:{enabled:true,trigger:'TIME' as const,value:'09:05',command:'private',name:'private'}}];
  const tick=(scope:string)=>new Triggers(scope,s).collect(rows,time,true,[]);
  assert.equal(tick('owner/one').length,1);
  assert.equal(tick('owner/one').length,0);
  assert.equal(tick('owner/two').length,1);
  assert.equal(tick('other/one').length,1);
  assert.ok(!JSON.stringify([...s.m]).includes('private'));
  time.setDate(15);
  assert.equal(tick('owner/one').length,1);
});
test('advisories persist per device and owner, and expire for a fresh receipt',()=>{
  const s=store(), item={key:'battery',receipt:'a',message:'private'};
  new Feedback('o/a',s).dismiss(item,100,true);
  const other={...item,receipt:'b'};
  assert.equal(new Feedback('o/a',s).allow(other,101),false);
  assert.equal(new Feedback('o/b',s).allow(other,101),true);
  assert.equal(new Feedback('o/a',s).allow(other,3600100),true);
  assert.ok(!JSON.stringify([...s.m]).includes('private'));
});
