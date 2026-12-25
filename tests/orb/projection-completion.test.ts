// Run: node --experimental-strip-types --test tests/orb/projection-completion.test.ts
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { completionShownAsDone, whisperCaptionFromState } from '../../jarvis-web/src/app/core/skydive/skydive-projection.ts';

const base = {
  schemaVersion: 'projection-v1', runId: 'r', conversationId: 'c', epoch: 1, revision: 1, state: 'COMPLETED',
  mode: 'DRIVE', actionId: null, observationId: null, effectStatus: null, evidenceRef: null, canStop: false,
  canResume: false, approvalPending: false, reasonCode: null, summary: '',
} as const;

test('Orb says done only for a verified effect', () => {
  assert.equal(completionShownAsDone({ ...base, goalVerified: true, outcome: 'VERIFIED' }), true);
  assert.equal(completionShownAsDone({ ...base, goalVerified: false, outcome: 'ANSWERED' }), false, 'an answer that did nothing is not done');
  assert.equal(completionShownAsDone({ ...base, goalVerified: false, outcome: 'UNVERIFIED' }), false);
  assert.equal(completionShownAsDone({ ...base }), false, 'an older server without the field is not done');
  assert.equal(completionShownAsDone({ ...base, state: 'EXECUTING', goalVerified: true }), false);
});

test('An unverified completion says so on the Orb', () => {
  assert.equal(whisperCaptionFromState({ ...base, outcome: 'UNVERIFIED', goalVerified: false }, true, ''), 'Đã làm, chưa xác minh được.');
  assert.equal(whisperCaptionFromState({ ...base, outcome: 'ANSWERED', goalVerified: false }, true, ''), '');
  assert.equal(whisperCaptionFromState({ ...base, outcome: 'VERIFIED', goalVerified: true }, true, ''), '');
});
