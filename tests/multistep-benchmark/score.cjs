#!/usr/bin/env node
// G4 two-mode benchmark scorer. Reads the operator's results TSV and the server log(s),
// joins on run id, and prints per-mode medians: model requests, model ms, stage ms, success.
// Usage: node score.cjs results.tsv server-*.log [more logs]
'use strict';
const fs = require('fs');

const SUMMARY = /NEXA native run summary run=([0-9a-f-]{36}) mode=(\w+) state=(\w+) modelRequests=(\d+) toolCalls=(\d+) selfChecks=(\d+)(?: modelMs=(\d+) stageMs=(\d+))?/;
const DIVERGED = /NEXA multistep diverged run=([0-9a-f-]{36}) step=\S+ reason=(\w+)/;

function parseLogs(texts) {
  const runs = new Map();
  for (const text of texts) for (const line of text.split(/\r?\n/)) {
    let m = SUMMARY.exec(line);
    if (m) {
      runs.set(m[1], { mode: m[2], state: m[3], modelRequests: +m[4], toolCalls: +m[5], selfChecks: +m[6],
        modelMs: m[7] === undefined ? null : +m[7], stageMs: m[8] === undefined ? null : +m[8],
        diverged: (runs.get(m[1]) || {}).diverged || [] });
      continue;
    }
    m = DIVERGED.exec(line);
    if (m) {
      const r = runs.get(m[1]) || { diverged: [] };
      r.diverged = (r.diverged || []).concat(m[2]);
      runs.set(m[1], r);
    }
  }
  return runs;
}

function parseResults(text) {
  return text.split(/\r?\n/).filter(l => l.trim() && !l.startsWith('#')).map(l => {
    const [kase, mode, run, success, note = ''] = l.split('\t');
    return { case: kase, mode, run, success: /^(yes|y|1|true)$/i.test((success || '').trim()), note };
  });
}

const median = xs => {
  const v = xs.filter(x => x !== null && x !== undefined).sort((a, b) => a - b);
  if (!v.length) return null;
  const k = Math.floor(v.length / 2);
  return v.length % 2 ? v[k] : (v[k - 1] + v[k]) / 2;
};

function score(results, runs) {
  const problems = [];
  const byMode = {};
  for (const r of results) {
    const log = runs.get(r.run);
    if (!log || !log.mode) { problems.push(`${r.case}/${r.mode}: run ${r.run} has no summary line in the logs`); continue; }
    if (log.mode !== r.mode) problems.push(`${r.case}: results say ${r.mode} but the server logged ${log.mode}`);
    const m = (byMode[log.mode] ||= { runs: 0, success: 0, modelRequests: [], modelMs: [], stageMs: [], selfChecks: 0, diverged: 0 });
    m.runs++; if (r.success) m.success++;
    m.modelRequests.push(log.modelRequests); m.modelMs.push(log.modelMs); m.stageMs.push(log.stageMs);
    m.selfChecks += log.selfChecks; m.diverged += (log.diverged || []).length;
  }
  const table = {};
  for (const [mode, m] of Object.entries(byMode)) table[mode] = {
    runs: m.runs, successRate: m.runs ? +(m.success / m.runs).toFixed(3) : 0,
    medianModelRequests: median(m.modelRequests), medianModelMs: median(m.modelMs), medianStageMs: median(m.stageMs),
    selfChecks: m.selfChecks, diverged: m.diverged,
  };
  return { table, problems };
}

module.exports = { parseLogs, parseResults, score, median };

if (require.main === module) {
  const [resultsPath, ...logs] = process.argv.slice(2);
  if (!resultsPath || !logs.length) { console.error('usage: node score.cjs results.tsv server.log [...]'); process.exit(2); }
  const out = score(parseResults(fs.readFileSync(resultsPath, 'utf8')), parseLogs(logs.map(p => fs.readFileSync(p, 'utf8'))));
  console.table(out.table);
  for (const p of out.problems) console.log('PROBLEM ' + p);
  process.exit(out.problems.length ? 1 : 0);
}
