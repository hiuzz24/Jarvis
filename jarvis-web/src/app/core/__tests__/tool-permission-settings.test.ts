import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

test('device settings render catalog rows with per-tool policy and server-declared trust', () => {
  const settings = readFileSync(new URL(
    '../../features/settings/sections/settings-permissions.ts', import.meta.url,
  ), 'utf8');
  const service = readFileSync(new URL('../services/tool-service.ts', import.meta.url), 'utf8');
  assert.match(settings, /this\.tools\.list\(\)[\s\S]*this\.catalog\.set\(tools\)/);
  assert.match(settings, /this\.catalog\(\)\.filter\(\(tool\) => tool\.enabled && !customRows\.has\(tool\.code\)\)/);
  const rows = settings.slice(settings.indexOf('id="catalog-automation-title"'));
  assert.match(rows, /@for \(item of catalogTools\(\); track item\.code\)/);
  assert.match(rows, /permission\(item\.code\); as entry/);
  assert.match(rows, /\[title\]="toolTitle\(item\)"/);
  assert.match(rows, /policy\(item\.code, 'ALWAYS_ASK'\)/);
  assert.match(rows, /@if \(entry\.emptyTrustedScope\)[\s\S]*policy\(item\.code, 'TRUSTED_SCOPE'\)/);
  assert.match(rows, /policy\(item\.code, 'BLOCKED'\)/);
  assert.match(settings, /setPolicy\(\s*device,\s*code,\s*mode,/);
  assert.match(service, /encodeURIComponent\(code\) \+ '\/policy',\s*\{ mode, trustedUrl, scope \}/);
});
