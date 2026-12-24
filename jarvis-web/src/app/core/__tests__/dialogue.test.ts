import test from 'node:test';
import assert from 'node:assert/strict';
import { Dialogue } from '../settings/dialogue.ts';

test('two follow-ups only after matching success and quiet after speech', () => {
  const d = new Dialogue(1);
  const tick = (time:number, busy=false) => d.tick(time,true,'turn','SUCCEEDED',busy);
  assert.equal(tick(2),'wait');
  d.submitted('turn');
  assert.equal(d.tick(5,true,'older','SUCCEEDED',false),'wait');
  assert.equal(tick(20),'wait');
  assert.equal(tick(2000,true),'wait');
  assert.equal(tick(2500),'wait');
  assert.equal(tick(4300),'listen');
  assert.equal(tick(6300),'wait');
  d.submitted('turn');
  assert.equal(tick(9000),'wait');
  assert.equal(tick(11000),'last');
});
test('no new mic on expiry, unsafe state, changed turn or failure', () => {
  const d = new Dialogue(0);
  d.submitted('turn');
  assert.equal(d.tick(2,true,'turn','RUNNING',false),'wait');
  assert.equal(d.tick(3,true,'other','SUCCEEDED',false),'end');
  assert.equal(d.tick(3,true,'turn','FAILED',false),'end');
  assert.equal(d.tick(3,false,'turn','SUCCEEDED',false),'end');
  assert.equal(d.tick(90000,true,'turn','SUCCEEDED',false),'end');
});
