'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { score, METHODS, KINDS } = require('./score.cjs');

const row = (appKind, method, extra = {}) => ({ appKind, method, foregroundBefore: 1, foregroundAfter: 1, targetRaised: false, effectObserved: true, ...extra });

test('a cell needs five clean repetitions or five explicit unsupported results', () => {
  const rows = [];
  for (const k of KINDS) for (const m of METHODS) for (let i = 0; i < 5; i++) rows.push(row(k, m));
  assert.equal(score(rows).verdict, 'COMPLETE');
  assert.equal(score(rows.slice(1)).verdict, 'INCOMPLETE');
  const unsupported = rows.map(r => (r.appKind === 'winui' && r.method === 'uia_scroll' ? { ...r, error: 'PATTERN_UNSUPPORTED' } : r));
  assert.equal(score(unsupported).verdict, 'COMPLETE');
});

test('errors and missing foreground evidence do not count as repetitions; raises are counted', () => {
  const rows = [];
  for (let i = 0; i < 5; i++) rows.push(row('chromium', 'postmessage_click', { targetRaised: i < 2 }));
  rows.push(row('chromium', 'postmessage_click', { error: 'ACCESS_DENIED' }));
  rows.push(row('chromium', 'postmessage_click', { foregroundAfter: undefined }));
  const cell = score(rows).cells['chromium/postmessage_click'];
  assert.deepEqual([cell.reps, cell.raised, cell.errors], [5, 2, 2]);
});
