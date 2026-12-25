// Run: node --experimental-strip-types --test tests/orb/control-priority.test.ts
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { CONTROL_RANK, resolveControl, type ControlSignal } from '../../jarvis-web/src/app/core/skydive/control-priority.ts';

const signals = Object.keys(CONTROL_RANK) as ControlSignal[];

test('Orb ranks match the Java table', () => {
  const java = readFileSync(new URL('../../jarvis-shared/src/main/java/dev/jarvis/shared/protocol/ControlPriority.java', import.meta.url), 'utf8');
  for (const s of signals) {
    const m = java.match(new RegExp(`\\b${s}\\((\\d+),`));
    assert.ok(m, s);
    assert.equal(Number(m[1]), CONTROL_RANK[s], s);
  }
});

test('every pair resolves to the stronger signal', () => {
  for (const a of signals) for (const b of signals) {
    const w = resolveControl(a, b);
    assert.ok(CONTROL_RANK[w] <= Math.min(CONTROL_RANK[a], CONTROL_RANK[b]), `${a}+${b}`);
  }
  assert.equal(resolveControl('OWNER_TAKEOVER', 'STOP'), 'STOP');
  assert.equal(resolveControl('STOP', 'OWNER_TAKEOVER'), 'STOP');
  assert.equal(resolveControl('PAUSE', 'NEW_COMMAND'), 'PAUSE');
});
