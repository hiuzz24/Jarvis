import test from 'node:test';
import assert from 'node:assert';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { flagDefaults, latestMigration, surefireTotals, parseArgs } from '../../scripts/candidate-preflight.mjs';

function tree(files) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'preflight-'));
  for (const [rel, text] of Object.entries(files)) {
    fs.mkdirSync(path.dirname(path.join(root, rel)), { recursive: true });
    fs.writeFileSync(path.join(root, rel), text);
  }
  return root;
}

test('finds the newest migration by number, not by name order', () => {
  const root = tree({ 'jarvis-server/src/main/resources/db/migration/V9__a.sql': '', 'jarvis-server/src/main/resources/db/migration/V57__b.sql': '', 'jarvis-server/src/main/resources/db/migration/V100__c.sql': '' });
  assert.strictEqual(latestMigration(root), 100);
});

test('an experimental flag turned on in config or a start script is a failure', () => {
  assert.deepStrictEqual(flagDefaults(tree({ 'jarvis-server/src/main/resources/application.yml': 'nexa:\n  agent: {}\n' })), []);
  assert.deepStrictEqual(flagDefaults(tree({ 'scripts/start-server.ps1': '$env:NEXA_NATIVE_MULTISTEP = "true"\n' })), ['scripts/start-server.ps1']);
  assert.deepStrictEqual(flagDefaults(tree({ 'jarvis-server/src/main/resources/application.yml': 'x: 1\n', 'nexa.cmd': 'java -Dnexa.native.multistep=true -jar s.jar\n' })), ['nexa.cmd']);
});

test('sums surefire reports whatever the attribute order', () => {
  const root = tree({
    'jarvis-server/target/surefire-reports/TEST-a.xml': '<?xml version="1.0"?><testsuite name="a" tests="4" errors="0" skipped="1" failures="0"></testsuite>',
    'jarvis-agent/target/surefire-reports/TEST-b.xml': '<?xml version="1.0"?><testsuite failures="1" errors="2" name="b" skipped="0" tests="5"></testsuite>',
  });
  const t = surefireTotals(root);
  assert.deepStrictEqual([t.tests, t.failures, t.errors, t.skipped, t.reports], [9, 1, 2, 1, 2]);
  assert.deepStrictEqual(t.failed, ['b']);
});

test('reads its options', () => {
  assert.deepStrictEqual(parseArgs(['--root', 'D:/jarvis', '--expect-migration', '57', '--json']), { root: 'D:/jarvis', expectMigration: 57, json: true });
});
