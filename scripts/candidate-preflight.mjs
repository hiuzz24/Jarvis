#!/usr/bin/env node
// G5 offline: read-only checks before packaging the next candidate (e.g. 1135).
// It builds nothing, installs nothing, calls no cloud service and changes no file.
// Usage: node scripts/candidate-preflight.mjs [--root D:/jarvis] [--expect-migration 57] [--json]
// Exit 0 when every check is PASS or INFO, 1 when any check is FAIL.
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

export function parseArgs(argv) {
  const out = { root: process.cwd(), expectMigration: null, json: false };
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === '--root') out.root = argv[++i];
    else if (argv[i] === '--expect-migration') out.expectMigration = Number(argv[++i]);
    else if (argv[i] === '--json') out.json = true;
  }
  return out;
}

function git(root, ...args) {
  try { return execFileSync('git', ['-C', root, ...args], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim(); }
  catch { return null; }
}

export function latestMigration(root) {
  const dir = path.join(root, 'jarvis-server/src/main/resources/db/migration');
  if (!fs.existsSync(dir)) return null;
  const versions = fs.readdirSync(dir).map(f => /^V(\d+)__/.exec(f)).filter(Boolean).map(m => Number(m[1]));
  return versions.length ? Math.max(...versions) : null;
}

// Experimental flags must ship OFF: they may be turned on per run, never baked into config or scripts.
export function flagDefaults(root) {
  const offenders = [];
  const files = [
    'jarvis-server/src/main/resources/application.yml',
    ...['scripts'].flatMap(d => fs.existsSync(path.join(root, d))
      ? fs.readdirSync(path.join(root, d)).filter(f => /\.(ps1|cmd|bat|mjs|js)$/.test(f) && f !== 'candidate-preflight.mjs').map(f => `${d}/${f}`) : []),
    'nexa.cmd', 'jarvis.cmd',
  ];
  for (const rel of files) {
    const p = path.join(root, rel);
    if (!fs.existsSync(p)) continue;
    const text = fs.readFileSync(p, 'utf8');
    if (/nexa\.native\.multistep\s*[=:]\s*true|NEXA_NATIVE_MULTISTEP\s*=\s*['"]?true/i.test(text)) offenders.push(rel);
  }
  return offenders;
}

export function surefireTotals(root) {
  const totals = { tests: 0, failures: 0, errors: 0, skipped: 0, reports: 0, failed: [] };
  for (const mod of ['jarvis-shared', 'jarvis-agent', 'jarvis-server']) {
    const dir = path.join(root, mod, 'target/surefire-reports');
    if (!fs.existsSync(dir)) continue;
    for (const f of fs.readdirSync(dir).filter(f => f.startsWith('TEST-') && f.endsWith('.xml'))) {
      const head = fs.readFileSync(path.join(dir, f), 'utf8').slice(0, 4000);
      const tag = /<testsuite\b[^>]*>/.exec(head);
      if (!tag) continue;
      const attr = name => Number((new RegExp(`\\b${name}="(\\d+)"`).exec(tag[0]) || [0, 0])[1]);
      totals.reports++;
      const failures = attr('failures'), errors = attr('errors');
      totals.tests += attr('tests'); totals.errors += errors; totals.skipped += attr('skipped'); totals.failures += failures;
      if (errors + failures) totals.failed.push(f.replace(/^TEST-|\.xml$/g, ''));
    }
  }
  return totals;
}

// Looks only at tracked text for obvious provider keys. It prints file names, never the match.
export function secretFiles(root) {
  const listed = git(root, 'ls-files');
  if (listed === null) return null;
  const hits = [];
  for (const rel of listed.split('\n')) {
    if (!rel || /\.(png|jpe?g|gif|ico|jar|exe|dll|onnx|bin|woff2?|zip|lock)$/i.test(rel)) continue;
    const p = path.join(root, rel);
    let text;
    try { const st = fs.statSync(p); if (st.size > 2_000_000) continue; text = fs.readFileSync(p, 'utf8'); } catch { continue; }
    if (/\bsk-[A-Za-z0-9]{32,}\b|\bgsk_[A-Za-z0-9]{40,}\b|-----BEGIN (RSA |EC )?PRIVATE KEY-----/.test(text)) hits.push(rel);
  }
  return hits;
}

export function run(opts) {
  const checks = [];
  const add = (name, status, detail) => checks.push({ name, status, detail });
  const head = git(opts.root, 'rev-parse', '--short', 'HEAD');
  const branch = git(opts.root, 'rev-parse', '--abbrev-ref', 'HEAD');
  const dirty = git(opts.root, 'status', '--porcelain');
  add('source', head ? 'INFO' : 'FAIL', head ? `${branch}@${head}` : 'not a git checkout');
  add('clean tree', dirty === '' ? 'PASS' : 'FAIL', dirty === '' ? 'no local changes' : `${(dirty || '').split('\n').filter(Boolean).length} changed paths; commit or stash before packaging`);
  const mig = latestMigration(opts.root);
  if (opts.expectMigration === null) add('migration', mig === null ? 'FAIL' : 'INFO', `latest V${mig}`);
  else add('migration', mig === opts.expectMigration ? 'PASS' : 'FAIL', `latest V${mig}, expected V${opts.expectMigration}`);
  const flags = flagDefaults(opts.root);
  add('experimental flags off', flags.length ? 'FAIL' : 'PASS', flags.length ? `turned on in ${flags.join(', ')}` : 'G4 multistep not enabled in config or scripts');
  const agents = fs.existsSync(path.join(opts.root, 'AGENTS.md')) ? fs.readFileSync(path.join(opts.root, 'AGENTS.md'), 'utf8') : '';
  add('flag exception documented', /nexa\.native\.multistep/.test(agents) ? 'PASS' : 'FAIL', 'AGENTS.md names the G4 flag');
  const t = surefireTotals(opts.root);
  if (!t.reports) add('offline tests', 'FAIL', 'no surefire reports; run the offline suites first');
  else add('offline tests', t.failures + t.errors ? 'FAIL' : 'PASS',
    `${t.tests} run, ${t.failures} failed, ${t.errors} errors, ${t.skipped} skipped` + (t.failed.length ? `; failing: ${t.failed.slice(0, 8).join(', ')}` : ''));
  const secrets = secretFiles(opts.root);
  add('no keys in tracked files', secrets === null ? 'FAIL' : secrets.length ? 'FAIL' : 'PASS',
    secrets === null ? 'git ls-files failed' : secrets.length ? `check ${secrets.join(', ')}` : 'no provider key pattern found');
  return { ok: !checks.some(c => c.status === 'FAIL'), checks };
}

if (import.meta.url === `file://${process.argv[1]}` || process.argv[1]?.endsWith('candidate-preflight.mjs')) {
  const opts = parseArgs(process.argv.slice(2));
  const result = run(opts);
  if (opts.json) console.log(JSON.stringify(result, null, 2));
  else {
    console.log('# Candidate preflight (read-only, offline)\n');
    for (const c of result.checks) console.log(`- ${c.status.padEnd(4)} ${c.name}: ${c.detail}`);
    console.log(`\n${result.ok ? 'READY FOR OWNER REVIEW' : 'NOT READY'} (packaging and install still need the Owner's approval)`);
  }
  process.exit(result.ok ? 0 : 1);
}
