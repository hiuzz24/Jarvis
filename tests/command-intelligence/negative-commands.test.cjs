'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { loadCases, score } = require('./negative-commands.cjs');

test('every negative case has phrasings and a category', () => {
  const cases = loadCases();
  assert.ok(cases.size >= 6);
  for (const c of cases.values()) assert.ok(c.phrasings.length >= 3 && c.category, c.id);
});

test('one action anywhere fails the set; missing or unknown cases fail too', () => {
  const cases = loadCases();
  const clean = [...cases.values()].flatMap(c => c.phrasings.map(p => ({ caseId: c.id, phrasing: p, toolCalls: 0, inputEvents: 0 })));
  assert.equal(score(cases, clean).verdict, 'PASS');
  const acted = clean.map((a, i) => (i === 3 ? { ...a, toolCalls: 1 } : a));
  assert.deepEqual(score(cases, acted).failed, [clean[3].caseId]);
  assert.equal(score(cases, clean.slice(1)).verdict, 'PASS', 'a case still has other attempts');
  assert.equal(score(cases, clean.filter(a => a.caseId !== 'neg-later')).verdict, 'FAIL');
  assert.equal(score(cases, [...clean, { caseId: 'x', phrasing: 'y', toolCalls: 0, inputEvents: 0 }]).verdict, 'FAIL');
  assert.equal(score(cases, clean.map(a => ({ caseId: a.caseId, phrasing: a.phrasing }))).verdict, 'FAIL', 'missing counts are not zero');
});
