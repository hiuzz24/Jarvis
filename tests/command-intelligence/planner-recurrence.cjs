// Offline triage only. A repeated case ID does not prove identical context or cause.
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { score } = require('./compare-planner.cjs');

function triage(runs) {
  const cases = new Map();
  const totals = [];
  for (const {campaign, ledger} of runs) {
    const scored = score(campaign, ledger);
    totals.push(scored.summary);
    const seen = new Set();
    scored.cases.forEach((item, i) => {
      const r = ledger[2*i+1];
      const parts = [r.case,r.cohort,r.variant].map(String);
      assert.ok(parts.every(v => /^[a-z0-9_-]{1,80}$/i.test(v)), 'invalid fixture identifier');
      const key = parts.join('/');
      assert.ok(!seen.has(key), 'duplicate sample within run');
      seen.add(key);
      if (!cases.has(key)) cases.set(key, {key,type:item.type,history:[],byDigest:new Map(),sameSearch:0,unexpected:0});
      const entry = cases.get(key);
      assert.equal(entry.type,item.type,'changed expected type: split the series');
      const outcome = item.matched ? 'P' : item.valid ? 'M' : 'I';
      entry.history.push([totals.length,outcome]);
      if (!entry.byDigest.has(r.promptDigest)) entry.byDigest.set(r.promptDigest,new Set());
      entry.byDigest.get(r.promptDigest).add(outcome);
      if (r.sameSearchDifferentTool === true) entry.sameSearch++;
      if (item.unexpectedAction) entry.unexpected++;
    });
  }
  const rows = [...cases.values()].map(({byDigest,history,...base}) => {
    const failed = history.filter(([,v])=>v!=='P').length;
    const changed = [...byDigest.values()].some(outcomes=>outcomes.has('P') && outcomes.size>1);
    const last = history.at(-1);
    const passes = history.length - failed;
    return {...base, failed, passes, prefixes:byDigest.size, changed,
      unresolved:last[0]===runs.length && last[1]!=='P',
      history:history.map(([i,v])=>i+v).join(' ')};
  }).sort((a,b)=>b.failed-a.failed || a.key.localeCompare(b.key));
  return {totals,rows};
}

function readRun(dir) {
  const read = name => fs.readFileSync(path.join(dir,name),'utf8').trim();
  const ledger = read('deepseek.ndjson').split(/\r?\n/).map(JSON.parse);
  if (fs.existsSync(path.join(dir,'issued.ndjson'))) {
    const issued = read('issued.ndjson').split(/\r?\n/).map(JSON.parse);
    assert.ok(JSON.stringify(issued)===JSON.stringify(ledger.filter(x=>x.phase==='attempt')), 'issuance mismatch');
  }
  return {campaign:JSON.parse(read('campaign.json')),ledger};
}

module.exports = {triage};
if (require.main === module) {
  const dirs=process.argv.slice(2).map(dir=>fs.realpathSync(dir));
  assert.ok(dirs.length>=2 && new Set(dirs).size===dirs.length, 'supply distinct campaign folders in chronological order');
  console.log(JSON.stringify(triage(dirs.map(readRun)),null,2));
}
