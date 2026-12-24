import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

import {
  ambientPositionLabel,
  deviceStatusLabel,
  filterSettingsSearch,
  formatDiagnosticToolJson,
  normalizeApplicationSnapshot,
  normalizeSettingsQuery,
  SETTINGS_SEARCH_ITEMS,
} from '../settings/settings-model.ts';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const jarvisWebSrc = path.resolve(__dirname, '../..');

function readRel(relPath: string): string {
  return fs.readFileSync(path.join(jarvisWebSrc, relPath), 'utf8');
}

function listFilesRec(dir: string): string[] {
  const results: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) results.push(...listFilesRec(full));
    else results.push(full);
  }
  return results;
}

test('filterSettingsSearch supports empty query and diacritic-insensitive Vietnamese matching across all 6 sections', () => {
  assert.ok(SETTINGS_SEARCH_ITEMS.length >= 14);
  assert.equal(normalizeSettingsQuery('  Điều   khiển & Âm lượng  '), 'dieu khien & am luong');

  const empty = filterSettingsSearch('   ');
  assert.deepEqual(empty.matchedSections, [
    'chung',
    'ai',
    'giong-noi',
    'quyen',
    'bo-nho',
    'thiet-bi',
    'chan-doan',
  ]);
  assert.equal(empty.items.length, 0);

  const cloud = filterSettingsSearch('cloud consent');
  assert.ok(cloud.matchedSections.includes('ai'));
  assert.ok(cloud.items.some((i) => i.id === 'ai-cloud-consent'));

  const volume = filterSettingsSearch('am luong');
  assert.ok(!volume.matchedSections.includes('giong-noi'));
  assert.ok(filterSettingsSearch('whisper').matchedSections.includes('giong-noi'));
  assert.equal(filterSettingsSearch('openrouter').items.length, 0);
  assert.ok(filterSettingsSearch('deepseek').matchedSections.includes('ai'));
  assert.ok(volume.matchedSections.includes('quyen'));

  const devices = filterSettingsSearch('thiet bi');
  assert.ok(devices.matchedSections.includes('thiet-bi'));

  const diag = filterSettingsSearch('json');
  assert.deepEqual(diag.matchedSections, ['chan-doan']);

  const none = filterSettingsSearch('khong-ton-tai-xyz');
  assert.deepEqual(none.matchedSections, []);
  assert.deepEqual(none.items, []);
});

test('normalizeApplicationSnapshot safely handles partial or missing /applications schemas without throwing', () => {
  const valid = normalizeApplicationSnapshot<{ id: string; name: string }>({
    loading: false,
    applications: [{ id: 'brave', name: 'Brave' }],
    error: null,
  });
  assert.equal(valid.loading, false);
  assert.equal(valid.applications.length, 1);
  assert.equal(valid.applications[0]?.name, 'Brave');
  assert.equal(valid.error, null);

  for (const malformed of [null, undefined, [], {}, { loading: false }, { applications: null }, { error: 'ERR' }]) {
    const res = normalizeApplicationSnapshot(malformed);
    assert.equal(Array.isArray(res.applications), true);
    assert.equal(res.applications.length, 0);
  }

  const loadingSnap = normalizeApplicationSnapshot({ loading: true });
  assert.equal(loadingSnap.loading, true);
  assert.equal(loadingSnap.applications.length, 0);
});

test('ambientPositionLabel, deviceStatusLabel, and formatDiagnosticToolJson return clean Vietnamese labels and JSON', () => {
  assert.equal(ambientPositionLabel('bottom-center'), 'Giữa đáy');
  assert.equal(ambientPositionLabel('bottom-right'), 'Góc phải đáy');
  assert.equal(ambientPositionLabel('free-float'), 'Tự do (kéo thả, nhớ vị trí)');
  assert.equal(ambientPositionLabel('unknown'), 'Tự do (kéo thả, nhớ vị trí)');

  assert.equal(deviceStatusLabel('ONLINE', true), 'Trực tuyến');
  assert.equal(deviceStatusLabel('OFFLINE', true), 'Ngoại tuyến');
  assert.equal(deviceStatusLabel('ONLINE', false), 'Không khả dụng');
  assert.equal(deviceStatusLabel('REVOKED', false), 'Đã thu hồi');

  const json = formatDiagnosticToolJson({
    id: 'req-1',
    toolCode: 'open_application',
    status: 'SUCCEEDED',
    riskLevel: 'LOW',
    deviceName: 'DESKTOP',
    errorCode: null,
    execution: { output: { processId: 1234 } },
  });
  const parsed = JSON.parse(json) as Record<string, unknown>;
  assert.equal(parsed['id'], 'req-1');
  assert.equal(parsed['toolCode'], 'open_application');
});

test('Settings sub-pages keep API contracts, enforce single Cloud Consent source, and remove English leftovers', () => {
  const settingsFiles = listFilesRec(path.join(jarvisWebSrc, 'features/settings'));
  const allSettingsText = settingsFiles.map((f) => fs.readFileSync(f, 'utf8')).join('\n');

  // Removed fake disabled Cloud Consent selects from Privacy/Permissions
  assert.equal(allSettingsText.includes('Bắt buộc bởi Backend'), false);
  assert.equal(allSettingsText.includes('Chưa hỗ trợ Server'), false);

  // Removed English parenthetical hints
  for (const forbidden of [
    '(Bottom Center)',
    '(Bottom Right)',
    '(Free Float)',
    '(Reduced Motion)',
    '(Model Chat)',
    '(Model Semantic Planner)',
    '(Daily Quota Fallback)',
    '(Temporary Availability Fallback)',
  ]) {
    assert.equal(
      allSettingsText.includes(forbidden),
      false,
      `Found leftover English parenthetical ${forbidden}`,
    );
  }

  // Cloud Consent panel exists strictly inside AI section
  const aiSec = readRel('features/settings/sections/settings-ai.ts');
  const permSec = readRel('features/settings/sections/settings-permissions.ts');
  const devSec = readRel('features/settings/sections/settings-devices.ts');
  const diagSec = readRel('features/settings/sections/settings-diagnostics.ts');
  const settingsShell = readRel('features/settings/settings.ts');

  assert.match(aiSec, /<nexa-cloud-consent-panel/);
  assert.equal(permSec.includes('<nexa-cloud-consent-panel'), false);
  assert.match(permSec, /aiAutoApprove/);
  assert.match(permSec, /setPolicy/);
  assert.match(permSec, /window\.confirm/);
  assert.match(permSec, /revokeAll/);

  assert.match(devSec, /<jarvis-devices/);
  assert.match(devSec, /<jarvis-installed-applications/);

  assert.match(diagSec, /formatDiagnosticToolJson/);
  assert.equal(permSec.includes('formatDiagnosticToolJson'), false);
  assert.equal(aiSec.includes('formatDiagnosticToolJson'), false);
  assert.equal(devSec.includes('formatDiagnosticToolJson'), false);

  assert.match(settingsShell, /id="settings-search"/);
  assert.match(settingsShell, /filterSettingsSearch/);
});

test('Auth, Devices, StatusIndicator, and InstalledApplications use Vietnamese messages, tokens, and safe snapshots', () => {
  const authService = readRel('core/services/auth-service.ts');
  assert.equal(authService.includes('JARVIS is unavailable'), false);
  assert.equal(authService.includes('This request was refused'), false);

  const ownerHtml = readRel('features/auth/owner-form.html');
  const ownerScss = readRel('features/auth/owner-form.scss');
  assert.equal(ownerHtml.includes('NEXA SENTIENT'), false);
  assert.equal(ownerHtml.includes('placeholder="owner"'), false);
  assert.equal(ownerScss.includes('#fecaca'), false);
  assert.match(ownerScss, /var\(--nx-float-paper\)/);
  assert.match(ownerScss, /forced-colors:\s*active/);

  const devicesTs = readRel('features/devices/devices.ts');
  assert.equal(devicesTs.includes('Could not create'), false);
  assert.equal(devicesTs.includes('Could not revoke'), false);

  const installedApps = readRel('features/tools/installed-applications.ts');
  assert.match(installedApps, /normalizeApplicationSnapshot/);
  assert.equal(installedApps.includes('JARVIS'), false);
  assert.equal(installedApps.includes('--surface-2'), false);
});
