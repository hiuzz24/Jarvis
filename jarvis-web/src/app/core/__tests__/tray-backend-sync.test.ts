import assert from 'node:assert/strict';
import test from 'node:test';
import {
  beginExecutionModeChange,
  beginLocalVadChange,
  finishExecutionModeChange,
  finishLocalVadChange,
  initialTrayBackendState,
  noFocusFromExecutionMode,
  targetModeFromNoFocus,
} from '../skydive/tray-backend-model.ts';

test('defaults keep BACKGROUND safe and local mic disabled', () => {
  const s = initialTrayBackendState();
  assert.equal(s.executionMode, 'BACKGROUND');
  assert.equal(noFocusFromExecutionMode(s.executionMode), true);
  assert.equal(s.localVadEnabled, false);
  assert.equal(targetModeFromNoFocus(true), 'BACKGROUND');
  assert.equal(targetModeFromNoFocus(false), 'DRIVE');
});

test('execution mode change stays unconfirmed until ack and rolls back on reject', () => {
  const initial = initialTrayBackendState();
  const started = beginExecutionModeChange(initial, 'DRIVE');
  assert.equal(started.state.executionMode, 'BACKGROUND');
  assert.equal(started.state.executionModeSync, 'pending');

  const failed = finishExecutionModeChange(started.state, started.seq, null);
  assert.equal(failed.executionMode, 'BACKGROUND');
  assert.equal(failed.executionModeSync, 'error');
  assert.match(failed.error, /Không thể đổi chế độ/);

  const second = beginExecutionModeChange(failed, 'DRIVE');
  const stale = finishExecutionModeChange(second.state, started.seq, 'DRIVE');
  assert.equal(stale.executionMode, 'BACKGROUND');
  assert.equal(stale.executionModeSync, 'pending');

  const acked = finishExecutionModeChange(second.state, second.seq, 'DRIVE');
  assert.equal(acked.executionMode, 'DRIVE');
  assert.equal(acked.executionModeSync, 'acked');
  assert.equal(acked.error, '');
});

test('local VAD blocks enabling without online agent and drops stale/switched device responses', () => {
  const initial = initialTrayBackendState();
  const noDevice = beginLocalVadChange(initial, null, false, true);
  assert.equal(noDevice.allowed, false);
  assert.equal(noDevice.state.localVadEnabled, false);

  const offline = beginLocalVadChange(initial, 'dev-1', false, true);
  assert.equal(offline.allowed, false);
  assert.equal(offline.state.localVadEnabled, false);
  assert.match(offline.state.error, /trực tuyến/);

  const started = beginLocalVadChange(initial, 'dev-1', true, true);
  assert.equal(started.allowed, true);
  assert.equal(started.state.localVadEnabled, false);
  assert.equal(started.state.localVadSync, 'pending');

  // Device switched mid-request: stale ack must be ignored.
  const switched = finishLocalVadChange(started.state, started.seq, 'dev-1', 'dev-2', true);
  assert.equal(switched.localVadEnabled, false);

  // Matching device and seq commits confirmed state.
  const acked = finishLocalVadChange(started.state, started.seq, 'dev-1', 'dev-1', true);
  assert.equal(acked.localVadEnabled, true);
  assert.equal(acked.localVadSync, 'acked');
});
