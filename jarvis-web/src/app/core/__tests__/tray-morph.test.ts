import assert from 'node:assert/strict';
import { test } from 'node:test';
import { LIVING_ORB } from '../design/design-tokens.ts';
import { ambientSize } from '../../features/ambient/ambient-model.ts';
import { canHideResult, collapseToOrb, DONE_TIMEOUT, doubleEscape, orbPhase } from '../../features/ambient/orb-model.ts';

const done = { decision:false, task:undefined, running:false, listening:false, thinking:false, error:false, done:true };

test('seven demo palettes and the actual completed phase do not override attention or errors', () => {
  assert.deepEqual(Object.keys(LIVING_ORB), ['idle','listening','thinking','executing','approval','done','error']);
  assert.equal(LIVING_ORB.approval.c1, '#f59e0b');
  assert.equal(LIVING_ORB.done.c2, '#34d399');
  assert.equal(orbPhase(done), 'done');
  assert.equal(orbPhase({...done, decision:true}), 'approval');
  assert.equal(orbPhase({...done, task:'WAITING_USER'}), 'private');
  assert.equal(orbPhase({...done, task:'PRIVATE'}), 'private');
  assert.equal(orbPhase({...done, running:true}), 'executing');
  assert.equal(orbPhase({...done, error:true}), 'error');
});

test('one pill can always be reopened during a task, and only pinned rest forces an idle orb', () => {
  assert.deepEqual(ambientSize('pill'), {width:412, height:176});
  for (const state of ['idle','error'] as const) {
    assert.equal(collapseToOrb(state, false, false), false);
  }
  assert.ok(collapseToOrb('idle',false,true));
  for (const state of ['listening','thinking','approval','private','executing','done'] as const) {
    assert.ok(collapseToOrb(state,false,false));
    assert.equal(collapseToOrb(state,true,false), false);
  }
});

test('5s retirement never hides active work, a pinned orb, a decision or an opened composer', () => {
  assert.equal(DONE_TIMEOUT, 5000);
  assert.ok(canHideResult('done',false,false,false));
  for (const state of ['thinking','approval','private','executing','listening','error','idle'] as const) {
    assert.equal(canHideResult(state,false,false,false),false);
  }
  assert.equal(canHideResult('done',true,false,false),false);
  assert.equal(canHideResult('done',false,true,false),false);
  assert.equal(canHideResult('done',false,false,true),false);
});

test('stop requires a second distinct Escape within 1 second, including near boot', () => {
  assert.equal(doubleEscape(100,null),false);
  assert.equal(doubleEscape(100,150),false);
  assert.equal(doubleEscape(500,0),true);
  assert.equal(doubleEscape(900,0),true);
  assert.equal(doubleEscape(1000,0),true);
  assert.equal(doubleEscape(100,100),false);
  assert.equal(doubleEscape(1001,0),false);
});
