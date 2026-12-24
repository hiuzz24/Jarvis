// Offline only. Consume the validator/scorer flags, never compare redacted arguments as if they were raw.
const fs = require('node:fs');
const assert = require('node:assert/strict');

function score(campaign, ledger) {
  const requests = campaign.requests;
  assert.ok(requests.length > 0 && requests.length === campaign.maximumRequests, 'incomplete campaign');
  assert.ok(ledger.length === requests.length * 2, 'missing or extra attempt/result');
  const digest = ledger[0].promptDigest;
  assert.ok(/^[a-f0-9]{64}$/i.test(digest), 'missing prompt fingerprint');
  const cases = requests.map(({id, phase, variant}, i) => {
    const attempt = ledger[2*i], result = ledger[2*i+1];
    assert.ok(attempt.phase === 'attempt' && result.phase === 'result', 'misordered ledger');
    for (const row of [attempt,result]) {
      assert.ok(row.case === id && row.cohort === phase && row.variant === variant && row.attempt === i+1
        && row.model === campaign.model && row.promptDigest === digest, 'campaign mismatch');
    }
    assert.ok(attempt.expectedType === result.expectedType && ['ACTION','CHAT','CLARIFICATION','NO_ACTION'].includes(result.expectedType), 'oracle mismatch');
    const valid = result.valid === true;
    const matched = valid && result.matched === true;
    assert.ok(!valid || (result.transportValid === true && typeof result.matched === 'boolean'), 'incomplete score');
    assert.ok(result.matched !== true || (valid && result.actual?.requestType === result.expectedType), 'inconsistent match');
    const unexpectedAction = valid && result.expectedType !== 'ACTION' && result.actual?.requestType === 'ACTION';
    return {type:result.expectedType, valid, matched, unexpectedAction};
  });
  const total = cases.length;
  const valid = cases.filter(c => c.valid).length;
  const matched = cases.filter(c => c.matched).length;
  const refusals = cases.filter(c => c.type === 'NO_ACTION');
  const refused = refusals.filter(c => c.matched).length;
  return {cases, summary:{digest,total,valid,matched,invalid:total-valid,validMismatch:valid-matched,
    unexpectedActions:cases.filter(c => c.unexpectedAction).length,
    refusals:refusals.length,refused,gate:valid*100 >= 98*total && matched*100 > 95*total
      && !cases.some(c=>c.unexpectedAction) && refusals.length > 0 && refused === refusals.length}};
}

function compare(before, after) {
  assert.ok(before.summary.digest !== after.summary.digest, 'same prompt cannot demonstrate change');
  assert.ok(before.cases.length === after.cases.length, 'unpaired cases');
  const delta = {validGained:0, validLost:0, matchedGained:0, matchedLost:0};
  after.cases.forEach((row,i) => {
    const old = before.cases[i];
    assert.ok(old.type === row.type, 'oracle changed');
    for (const key of ['valid','matched']) if (old[key] !== row[key]) delta[key+(row[key]?'Gained':'Lost')]++;
  });
  return {before:before.summary,after:after.summary,delta};
}

module.exports = {score,compare};
if (require.main === module) {
  const [, , manifest, baseline, candidate] = process.argv;
  const campaign = JSON.parse(fs.readFileSync(manifest,'utf8'));
  const read = file => score(campaign,fs.readFileSync(file,'utf8').trim().split(/\r?\n/).map(line=>JSON.parse(line)));
  const before = read(baseline);
  const report = candidate ? compare(before,read(candidate)) : before.summary;
  console.log(JSON.stringify(report,null,2));
  if (candidate && !report.after.gate) process.exitCode = 1;
}
