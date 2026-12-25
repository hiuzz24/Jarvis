'use strict';
// node tests/background-input/score.cjs <run.jsonl> [minReps]
const fs = require('node:fs');
const METHODS = ['uia_invoke_or_toggle', 'uia_setvalue_same', 'uia_scroll', 'msaa_default_action', 'postmessage_click', 'sendinput_click'];
const KINDS = ['win32_classic', 'winui', 'chromium', 'electron'];

function score(rows, minReps = 5) {
  const cells = {};
  for (const k of KINDS) for (const m of METHODS) cells[`${k}/${m}`] = { reps: 0, raised: 0, effect: 0, errors: 0, unsupported: 0 };
  for (const r of rows) {
    const cell = cells[`${r.appKind}/${r.method}`];
    if (!cell) continue;
    if (r.error === 'PATTERN_UNSUPPORTED') { cell.unsupported++; continue; }
    if (r.error) { cell.errors++; continue; }
    if (typeof r.foregroundBefore !== 'number' || typeof r.foregroundAfter !== 'number') { cell.errors++; continue; }
    cell.reps++;
    if (r.targetRaised === true) cell.raised++;
    if (r.effectObserved === true) cell.effect++;
  }
  const incomplete = Object.entries(cells).filter(([, c]) => c.reps < minReps && c.unsupported < minReps).map(([k]) => k);
  return { verdict: incomplete.length ? 'INCOMPLETE' : 'COMPLETE', minReps, incomplete, cells };
}

if (require.main === module) {
  const rows = fs.readFileSync(process.argv[2], 'utf8').split(/\r?\n/).filter(Boolean).map(l => JSON.parse(l));
  const result = score(rows, Number(process.argv[3] || 5));
  console.log(JSON.stringify(result, null, 1));
  process.exitCode = result.verdict === 'COMPLETE' ? 0 : 1;
}
module.exports = { score, METHODS, KINDS };
