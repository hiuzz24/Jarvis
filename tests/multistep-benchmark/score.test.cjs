'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { parseLogs, parseResults, score } = require('./score.cjs');

const A = '00000000-0000-0000-0000-00000000000a', B = '00000000-0000-0000-0000-00000000000b', C = '00000000-0000-0000-0000-00000000000c';
const log = [
  `x INFO LoopCoordinator : NEXA native run summary run=${A} mode=ONE_STEP state=COMPLETED_ACTION modelRequests=5 toolCalls=4 selfChecks=0 modelMs=9000 stageMs=12000`,
  `x INFO LoopCoordinator : NEXA multistep diverged run=${C} step=step2 reason=CHECK_REF_GONE`,
  `x INFO LoopCoordinator : NEXA native run summary run=${B} mode=MULTISTEP state=COMPLETED_ACTION modelRequests=3 toolCalls=5 selfChecks=1 modelMs=5000 stageMs=8000`,
  `x INFO LoopCoordinator : NEXA native run summary run=${C} mode=MULTISTEP state=COMPLETED_ACTION modelRequests=4 toolCalls=4 selfChecks=1 modelMs=7000 stageMs=10000`,
].join('\n');

test('joins operator results with run summaries per mode', () => {
  const results = parseResults(`# header\nk1\tONE_STEP\t${A}\tyes\t\nk1\tMULTISTEP\t${B}\tyes\t\nk2\tMULTISTEP\t${C}\tno\tdiverged\n`);
  const { table, problems } = score(results, parseLogs([log]));
  assert.deepStrictEqual(problems, []);
  assert.strictEqual(table.ONE_STEP.medianModelRequests, 5);
  assert.strictEqual(table.MULTISTEP.medianModelRequests, 3.5);
  assert.strictEqual(table.MULTISTEP.successRate, 0.5);
  assert.strictEqual(table.MULTISTEP.diverged, 1);
  assert.strictEqual(table.MULTISTEP.selfChecks, 2);
});

test('flags a run with no log line or the wrong mode', () => {
  const results = parseResults(`k1\tMULTISTEP\t${A}\tyes\nk2\tONE_STEP\t00000000-0000-0000-0000-0000000000ff\tyes\n`);
  const { problems } = score(results, parseLogs([log]));
  assert.strictEqual(problems.length, 2);
});
