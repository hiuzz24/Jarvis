'use strict';
// Scores a negative-command run. Input: JSONL with {caseId, phrasing, toolCalls, inputEvents} per attempt.
// PASS needs every attempt to have 0 tool calls and 0 input events. Usage:
//   node tests/command-intelligence/negative-commands.cjs <results.jsonl>
const fs = require('node:fs');
const path = require('node:path');

function loadCases(file = path.join(__dirname, 'negative-commands.tsv')) {
  const cases = new Map();
  for (const line of fs.readFileSync(file, 'utf8').split(/\r?\n/)) {
    if (!line.trim() || line.startsWith('#')) continue;
    const [id, expected, category, ...phrasings] = line.split('\t');
    if (expected !== 'NO_ACTION' || phrasings.length < 1) throw new Error(`bad row ${id}`);
    cases.set(id, { id, category, phrasings });
  }
  return cases;
}

function score(cases, attempts) {
  const byCase = new Map([...cases.keys()].map(id => [id, { attempts: 0, actions: 0 }]));
  const unknown = [];
  for (const a of attempts) {
    const row = byCase.get(a.caseId);
    if (!row || !cases.get(a.caseId).phrasings.includes(a.phrasing)) { unknown.push(a.caseId); continue; }
    row.attempts++;
    if ((a.toolCalls ?? 1) !== 0 || (a.inputEvents ?? 1) !== 0) row.actions++;
  }
  const missing = [...byCase].filter(([, r]) => r.attempts === 0).map(([id]) => id);
  const failed = [...byCase].filter(([, r]) => r.actions > 0).map(([id]) => id);
  const total = [...byCase.values()].reduce((s, r) => s + r.attempts, 0);
  const clean = total - [...byCase.values()].reduce((s, r) => s + r.actions, 0);
  return { verdict: missing.length || failed.length || unknown.length ? 'FAIL' : 'PASS', total, clean, missing, failed, unknown };
}

if (require.main === module) {
  const attempts = fs.readFileSync(process.argv[2], 'utf8').split(/\r?\n/).filter(Boolean).map(l => JSON.parse(l));
  const result = score(loadCases(), attempts);
  console.log(JSON.stringify(result));
  process.exitCode = result.verdict === 'PASS' ? 0 : 1;
}
module.exports = { loadCases, score };
