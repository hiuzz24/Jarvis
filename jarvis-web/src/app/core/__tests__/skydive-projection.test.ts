import assert from 'node:assert/strict';
import test from 'node:test';
import {
  applyProjection,
  pauseAction,
  windowChoiceTurn,
  type CoordinatorProjection,
  captionFades,
  orbModeFromProjection,
  shouldDisplayTurnNote,
  whisperCaptionFromState,
} from '../skydive/skydive-projection.ts';

function proj(overrides: Partial<CoordinatorProjection> = {}): CoordinatorProjection {
  return {
    schemaVersion: 'projection-v2',
    runId: 'run-1',
    conversationId: 'conv-1',
    epoch: 1,
    revision: 1,
    state: 'DECIDING',
    mode: 'BACKGROUND',
    actionId: null,
    observationId: null,
    effectStatus: null,
    evidenceRef: null,
    canStop: true,
    canResume: false,
    approvalPending: false,
    reasonCode: null,
    summary: '',
    ...overrides,
  };
}

test('drops stale epochs/revisions and detects revision gap for snapshot resync', () => {
  const base = proj({ epoch: 2, revision: 5, state: 'EXECUTING' });
  assert.equal(applyProjection(base, proj({ epoch: 1, revision: 99 })).accepted, false);
  assert.equal(applyProjection(base, proj({ epoch: 2, revision: 4 })).accepted, false);

  const gapped = applyProjection(base, proj({ epoch: 2, revision: 8, state: 'VERIFYING' }));
  assert.equal(gapped.accepted, true);
  assert.equal(gapped.needsSnapshotResync, true);

  const nextEpoch = applyProjection(base, proj({ epoch: 3, revision: 1, state: 'STOPPED' }));
  assert.equal(nextEpoch.accepted, true);
  assert.equal(nextEpoch.needsSnapshotResync, false);
});

test('never paints executing for WAIT_USER, PAUSED_OWNER, BLOCKED, or UNKNOWN', () => {
  for (const state of ['WAIT_USER', 'PAUSED_OWNER', 'BLOCKED', 'UNKNOWN', 'STOPPED', 'PARTIAL'] as const) {
    assert.notEqual(orbModeFromProjection(proj({ state }), false, false), 'executing');
  }
  assert.equal(orbModeFromProjection(proj({ state: 'WAIT_APPROVAL' }), false, false), 'approval');
  assert.equal(orbModeFromProjection(proj({ state: 'OBSERVING' }), false, false), 'executing');
});

test('disconnect does not fake COMPLETED or STOPPED and startup suppresses historical reply notes', () => {
  assert.equal(whisperCaptionFromState(proj({ state: 'EXECUTING' }), false, ''), 'Mất kết nối máy chủ.');
  assert.equal(whisperCaptionFromState(proj({ state: 'EXECUTING' }), true, 'Đã chặn cục bộ; chưa xác nhận dừng trên máy chủ.'),
    'Đã chặn cục bộ; chưa xác nhận dừng trên máy chủ.');
  assert.equal(shouldDisplayTurnNote('old-turn', 'old-turn', true), false);
  assert.equal(shouldDisplayTurnNote('new-turn', 'old-turn', true), true);
  assert.equal(shouldDisplayTurnNote('any-turn', null, false), false);
});

test('distinguishes STOPPING, STOPPED, and FAILED stop projection states cleanly', () => {
  assert.equal(orbModeFromProjection(proj({ state: 'STOPPING' }), false, false), 'executing');
  assert.equal(whisperCaptionFromState(proj({ state: 'STOPPING' }), true, ''), 'Đang dừng thao tác…');
  assert.notEqual(orbModeFromProjection(proj({ state: 'STOPPED' }), false, false), 'executing');
  assert.equal(whisperCaptionFromState(proj({ state: 'STOPPED' }), true, ''), 'Đã dừng an toàn.');
  assert.notEqual(orbModeFromProjection(proj({ state: 'FAILED' }), false, false), 'executing');
  assert.equal(whisperCaptionFromState(proj({ state: 'FAILED' }), true, ''), 'Dừng chưa hoàn tất — kiểm tra thao tác đang chạy.');
});

test('only captions of a finished run fade; an unconfirmed Stop and Owner prompts stay', () => {
  for (const state of ['STOPPED', 'COMPLETED', 'PARTIAL', 'UNKNOWN'] as const) assert.equal(captionFades(proj({ state }), true, false), true);
  for (const state of ['EXECUTING', 'WAIT_APPROVAL', 'WAIT_USER', 'STOPPING', 'FAILED', 'BLOCKED'] as const) assert.equal(captionFades(proj({ state }), true, false), false);
  assert.equal(captionFades(proj({ state: 'STOPPED' }), true, true), false);
  assert.equal(captionFades(proj({ state: 'STOPPED' }), false, false), false);
});

test('pause and resume stay bound to the latest live run and never replace Stop', () => {
  for (const state of ['OBSERVING','DECIDING','EXECUTING','VERIFYING','WAIT_APPROVAL'] as const) {
    assert.equal(pauseAction(proj({ state }), 'run-1', true, false), 'pause');
  }
  const paused = proj({ state: 'PAUSED_OWNER', canResume: true, reasonCode: 'OWNER_PAUSED' });
  assert.equal(pauseAction(paused,'run-1',true,false), 'resume');
  assert.equal(whisperCaptionFromState(paused, true, ''), 'Đã tạm dừng.');
  assert.equal(pauseAction(paused,'run-2',true,false), null);
  assert.equal(pauseAction(paused,'run-1',false,false), null);
  assert.equal(pauseAction(paused,'run-1',true,true), null);
  assert.equal(pauseAction({ ...paused, canResume: false },'run-1',true,false), null);
  assert.equal(pauseAction({ ...paused, approvalPending: true },'run-1',true,false), null);
  for (const state of ['WAIT_USER','STOPPING','STOPPED','BLOCKED','FAILED','IDLE','COMPLETED'] as const)
    assert.equal(pauseAction({ ...paused, state },'run-1',true,false), null);
});

test('a window question binds to the current conversation, turn and trusted live projection only', () => {
  const asking = proj({ state: 'WAIT_USER', reasonCode: 'WINDOW_SCOPE_CHOICE', canResume: true });
  const active = (p: CoordinatorProjection) => windowChoiceTurn(p, 'run-1', 'conv-1', true, false);
  assert.equal(active(asking), 'run-1');
  assert.equal(pauseAction(asking, 'run-1', true, false), null);
  assert.equal(windowChoiceTurn(asking, 'run-1', 'conv-1', false, false), null);
  assert.equal(windowChoiceTurn(asking, 'run-1', 'conv-1', true, true), null);
  for (const p of [
    proj({ ...asking, state: 'STOPPED' }), proj({ ...asking, runId: 'other' }),
    proj({ ...asking, conversationId: 'other' }), proj({ ...asking, canResume: false }),
    proj({ ...asking, approvalPending: true }), proj({ ...asking, canStop: false }),
    proj({ ...asking, reasonCode: 'PRIVATE' }), proj({ ...asking, state: 'PAUSED_OWNER' }),
    proj({ ...asking, reasonCode: 'STEERING_HANDOFF_UNCERTAIN' }),
  ]) assert.equal(active(p), null);
});

test('shows filtered actionLabel only during EXECUTING and falls back safely', () => {
  assert.equal(whisperCaptionFromState(proj({ state: 'EXECUTING', actionLabel: 'Bấm nút tìm' }), true, ''), 'Bấm nút tìm');
  assert.equal(whisperCaptionFromState(proj({ state: 'EXECUTING', actionLabel: '   ' }), true, ''), 'Đang thao tác…');
  assert.equal(whisperCaptionFromState(proj({ state: 'EXECUTING', actionLabel: null }), true, ''), 'Đang thao tác…');
  assert.equal(whisperCaptionFromState(proj({ state: 'EXECUTING' }), true, ''), 'Đang thao tác…');
  for (const state of ['OBSERVING', 'DECIDING', 'VERIFYING', 'STOPPING', 'STOPPED', 'COMPLETED'] as const) {
    assert.notEqual(whisperCaptionFromState(proj({ state, actionLabel: 'Bấm nút tìm' }), true, ''), 'Bấm nút tìm');
  }
  assert.equal(whisperCaptionFromState(proj({ state: 'EXECUTING', actionLabel: 'Bấm nút tìm' }), false, ''), 'Mất kết nối máy chủ.');
  assert.equal(whisperCaptionFromState(proj({ state: 'EXECUTING', actionLabel: 'Bấm nút tìm' }), true, 'Đang dừng cục bộ.'), 'Đang dừng cục bộ.');
});

test('v2 requests and v1 fallback preserve Stop and choice, reject unknown and stale snapshots', () => {
  const legacy = proj({ schemaVersion: 'projection-v1', state: 'EXECUTING', actionLabel: 'Nhãn không tin' });
  assert.equal(applyProjection(null, legacy).accepted, true);
  assert.equal(whisperCaptionFromState(legacy, true, ''), 'Đang thao tác…');
  assert.equal(pauseAction(legacy, 'run-1', true, false), 'pause');
  const asking = { ...legacy, state: 'WAIT_USER' as const, canResume: true, reasonCode: 'WINDOW_SCOPE_CHOICE' };
  assert.equal(windowChoiceTurn(asking, 'run-1', 'conv-1', true, false), 'run-1');
  const current = proj({ state: 'STOPPED', revision: 4, canStop: false });
  assert.equal(applyProjection(legacy, current).projection, current);
  assert.equal(applyProjection(current, legacy).projection, current);
  const unsupported = { ...asking, schemaVersion: 'projection-v3', revision: 5 };
  assert.equal(applyProjection(current, unsupported).accepted, false);
  assert.equal(windowChoiceTurn(unsupported, 'run-1', 'conv-1', true, false), null);
  assert.equal(pauseAction({ ...unsupported, state: 'EXECUTING' }, 'run-1', true, false), null);
});
