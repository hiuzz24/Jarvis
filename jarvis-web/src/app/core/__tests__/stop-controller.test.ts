import assert from 'node:assert/strict';
import test from 'node:test';
import { activatesStop, StopCoordinatorModel } from '../skydive/stop-controller.ts';

test('anti-re-entry prevents native double-Esc from echoing back to native trigger', () => {
  const model = new StopCoordinatorModel();
  assert.equal(model.shouldNotifyNative('ui'), true);
  assert.equal(model.shouldNotifyNative('hotkey'), true);
  assert.equal(model.shouldNotifyNative('native'), false);
});

test('in-flight HTTP send arriving after Stop is fenced and must be cancelled', () => {
  const model = new StopCoordinatorModel();
  const sendEpoch = model.beginSend();
  const stop = model.beginStop([], true);
  assert.equal(model.shouldCancelLateTurn(sendEpoch), true);
  assert.equal(model.canAutoResume(), false);
  assert.equal(model.recordLateTurnCancel(stop.epoch), true);
  assert.equal(model.snapshot().status, 'local_blocked_pending_ack');
  model.recordAck(stop.epoch, true);
  assert.equal(model.snapshot().status, 'local_blocked_pending_ack');
  model.recordAck(stop.epoch, true);
  assert.equal(model.snapshot().status, 'stopped_acked');
  assert.match(model.snapshot().message, /chưa xác minh Agent/);
});

test('unacknowledged server cancel or network error never fakes STOPPED', () => {
  const model = new StopCoordinatorModel();
  const stop = model.beginStop(['turn-1', 'turn-2'], true);
  assert.equal(stop.turnIds.length, 2);
  assert.equal(model.snapshot().status, 'local_blocked_pending_ack');
  model.recordAck(stop.epoch, true);
  model.recordAck(stop.epoch, false);
  assert.equal(model.snapshot().status, 'local_blocked_unacked');
  model.recordAck(stop.epoch, true);
  assert.equal(model.snapshot().status, 'local_blocked_unacked');
  assert.match(model.snapshot().message, /Đã chặn cục bộ/);
  assert.match(model.snapshot().message, /chưa xác nhận/);
  assert.equal(model.canAutoResume(), false);
});

test('stale acks from prior stop epoch are ignored', () => {
  const model = new StopCoordinatorModel();
  const first = model.beginStop(['turn-old'], false);
  const second = model.beginStop(['turn-new'], false);
  model.recordAck(first.epoch, false);
  assert.equal(model.snapshot().status, 'local_blocked_pending_ack');
  assert.equal(model.snapshot().failedAcks, 0);
  model.recordAck(second.epoch, true);
  assert.equal(model.snapshot().status, 'stopped_acked');
});

test('Stop starts on primary press exactly once and remains keyboard accessible', () => {
  const down = { type: 'pointerdown', button: 0, isPrimary: true, detail: 0 };
  const click = { type: 'click', button: 0, detail: 1 };
  assert.equal(activatesStop(down), true);
  assert.equal(activatesStop(click), false);
  assert.equal(activatesStop({ ...click, detail: 0 }), true);
  assert.equal(activatesStop({ ...down, isPrimary: false }), false);
  assert.equal(activatesStop({ ...down, button: 2 }), false);
  assert.equal(activatesStop({ ...down, type: 'pointerup' }), false);
});
