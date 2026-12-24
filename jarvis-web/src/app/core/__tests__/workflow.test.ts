import { relatedTitles } from '../settings/memory-model.ts';
import test from 'node:test';
import assert from 'node:assert/strict';
import { byName, Triggers } from '../settings/workflow-model.ts';

test('local retrieval ranks titles, caps and hides when empty', () => {
  const threads = [...Array(8).fill({title:'học'}),{title:'Học nhạc'}];
  assert.deepEqual(relatedTitles(threads,''),[]);
  assert.equal(relatedTitles(threads,'HỌC nhạc')[0].title,'Học nhạc');
  assert.equal(relatedTitles(threads,'học').length,5);
});

const manual = {id:'a',spec:{name:'Học bài',command:'mở trình duyệt',trigger:'MANUAL' as const,value:'',enabled:true}};
test('exact alias, dictation punctuation, disabled and ambiguous names', () => {
  assert.equal(byName([manual],'HỌC BÀI.'),manual);
  assert.equal(byName([manual],'Học bài rồi nghỉ'),undefined);
  assert.equal(byName([manual,manual],'Học bài'),undefined);
  assert.equal(byName([{...manual,spec:{...manual.spec,enabled:false}}],'Học bài'),undefined);
});
test('once daily, offline transition and fresh app receipts only', () => {
  const events = new Triggers(), now = new Date(2026,11,13,9,5);
  const rows = (['TIME','ONLINE','APP'] as const).map((trigger,i) => ({id:trigger,spec:{...manual.spec,trigger,value:['09:05','','Brave'][i]}}));
  const run = (online:boolean,id:string) => events.collect(rows,now,online,[{id,name:'brave'}]).map(r=>r.id);
  assert.deepEqual(run(true,'1'),['TIME']);
  assert.deepEqual(run(true,'1'),[]);
  assert.deepEqual(run(false,'1'),[]);
  assert.deepEqual(run(true,'2'),['ONLINE','APP']);
  now.setDate(14);
  assert.deepEqual(run(true,'2'),['TIME']);
});
