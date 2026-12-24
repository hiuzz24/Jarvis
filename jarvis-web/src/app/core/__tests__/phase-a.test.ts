import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

import {
  evaluateAllPaletteContrasts,
  NEXA_TOKEN_PALETTES,
  contrastRatio,
} from '../design/design-tokens.ts';
import {
  buildCommandPaletteItems,
  filterCommandPaletteItems,
  normalizeSearchText,
} from '../navigation/command-palette-model.ts';
import { deriveConnectionStatus } from '../navigation/connection-status.ts';
import {
  formatDocumentTitle,
  legacyTabToSection,
  normalizeSettingsSection,
  resolveAppRedirect,
  sectionToLegacyTab,
  SETTINGS_SECTIONS,
} from '../navigation/nexa-routes.ts';
import {
  computeReconnectDelayMs,
  initialReconnectState,
  MANUAL_RETRY_THRESHOLD,
  onReconnectFailure,
  onReconnectReset,
  RECONNECT_BASE_MS,
  RECONNECT_MAX_MS,
} from '../navigation/reconnect-policy.ts';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const jarvisWebSrc = path.resolve(__dirname, '../..');

test('all dark and light token contrast pairs across 3 themes satisfy WCAG AA (>= 4.5:1)', () => {
  const rows = evaluateAllPaletteContrasts();
  assert.equal(rows.length, 19 * 6);
  const failed = rows.filter((r) => !r.pass);
  assert.deepEqual(failed, [], `Failed contrast rows: ${JSON.stringify(failed)}`);
  assert.ok(contrastRatio('#e6e5ee', '#0b0c10') >= 12);
  assert.ok(contrastRatio('#1a1d29', '#f5f6fa') >= 12);
});

test('styles.scss declares all canonical tokens, theme palettes, legacy aliases, and accessibility media rules without remote fonts', () => {
  const scss = fs.readFileSync(path.join(jarvisWebSrc, '../styles.scss'), 'utf8');

  const requiredTokens = [
    '--nx-bg:',
    '--nx-bg-raised:',
    '--nx-text:',
    '--nx-text-strong:',
    '--nx-muted:',
    '--nx-border:',
    '--nx-accent:',
    '--nx-ok:',
    '--nx-ok-subtle:',
    '--nx-warn:',
    '--nx-warn-subtle:',
    '--nx-danger:',
    '--nx-danger-subtle:',
    '--nx-info:',
    '--nx-info-subtle:',
    '--nx-focus:',
    '--nx-dur-1: 75ms;',
    '--nx-dur-2: 100ms;',
    '--nx-dur-3: 180ms;',
    '--nx-dur-4: 300ms;',
    '--nx-radius-sm: 6px;',
    '--nx-radius-md: 10px;',
    '--nx-radius-lg: 14px;',
    '--nx-radius-xl: 20px;',
    '--nx-text-xs: 11px;',
    '--nx-text-sm: 12px;',
    '--nx-text-md: 14px;',
    '--nx-text-lg: 16px;',
    '--nx-space-1: 4px;',
    '--nx-space-8: 32px;',
    '--nx-canvas:',
    '--bg-canvas:',
    '--surface-1:',
    '--text-primary:',
    '--accent-primary:',
  ];

  for (const token of requiredTokens) {
    assert.ok(scss.includes(token), `styles.scss missing token declaration: ${token}`);
  }

  for (const theme of ['ethereal', 'humanized', 'monochrome'] as const) {
    assert.ok(scss.includes(`--nx-bg: ${NEXA_TOKEN_PALETTES.dark[theme].bg};`));
    assert.ok(scss.includes(`--nx-accent: ${NEXA_TOKEN_PALETTES.dark[theme].accent};`));
    assert.ok(scss.includes(`--nx-bg: ${NEXA_TOKEN_PALETTES.light[theme].bg};`));
    assert.ok(scss.includes(`--nx-accent: ${NEXA_TOKEN_PALETTES.light[theme].accent};`));
  }

  assert.match(scss, /@media \(prefers-reduced-motion: reduce\)/);
  assert.match(scss, /@media \(forced-colors: active\)/);
  assert.equal(/https?:\/\//i.test(scss), false, 'styles.scss must not contain remote URLs');
  assert.equal(/Instrument Sans|JetBrains Mono/i.test(scss), false, 'styles.scss must not use OpenClaw fonts');
});

test('route normalization, redirects, and Angular routes configuration stay aligned', () => {
  assert.equal(SETTINGS_SECTIONS.length, 7);
  for (const section of SETTINGS_SECTIONS) {
    assert.equal(normalizeSettingsSection(section.id), section.id);
    assert.equal(normalizeSettingsSection(section.legacyTabId), section.id);
    assert.equal(legacyTabToSection(sectionToLegacyTab(section.id)), section.id);
  }
  assert.equal(normalizeSettingsSection('unknown-tab'), 'chung');
  assert.equal(normalizeSettingsSection(null), 'chung');

  assert.equal(resolveAppRedirect('/chat'), '/');
  assert.equal(resolveAppRedirect('/chat?foo=bar'), '/?foo=bar');
  assert.equal(resolveAppRedirect('/devices'), '/settings/thiet-bi');
  assert.equal(resolveAppRedirect('/devices/'), '/settings/thiet-bi');
  assert.equal(resolveAppRedirect('/tools'), '/settings/quyen');
  assert.equal(resolveAppRedirect('/history'), '/');
  assert.equal(resolveAppRedirect('/settings'), '/settings/chung');
  assert.equal(resolveAppRedirect('/settings/ai'), null);

  const routesFile = fs.readFileSync(path.join(jarvisWebSrc, 'app.routes.ts'), 'utf8');
  assert.match(routesFile, /path:\s*'chat'.*redirectTo:\s*''/);
  assert.match(routesFile, /path:\s*'settings'.*redirectTo:\s*''/);
  assert.match(routesFile, /path:\s*'overlay'/);
  assert.match(routesFile, /path:\s*'tray-popover'/);
  assert.match(routesFile, /path:\s*'settings\/:section'/);
  assert.match(routesFile, /path:\s*'devices'.*redirectTo:\s*''/);
  assert.match(routesFile, /path:\s*'tools'.*redirectTo:\s*''/);
  assert.match(routesFile, /path:\s*'history'.*redirectTo:\s*''/);
});

test('formatDocumentTitle prefixes only positive pending approval counts', () => {
  assert.equal(formatDocumentTitle(0), 'NEXA');
  assert.equal(formatDocumentTitle(-1), 'NEXA');
  assert.equal(formatDocumentTitle(Number.NaN), 'NEXA');
  assert.equal(formatDocumentTitle(1), '(1) NEXA');
  assert.equal(formatDocumentTitle(3), '(3) NEXA');
});

test('deriveConnectionStatus shows manual retry button after threshold while keeping background recovery messaging', () => {
  const connected = deriveConnectionStatus({
    serverConnected: true,
    showManualRetry: false,
    hasPairedDevice: true,
    agentOnline: true,
  });
  assert.equal(connected.state, 'connected');
  assert.equal(connected.label, 'Đã kết nối');
  assert.equal(connected.showRetry, false);

  const agentOffline = deriveConnectionStatus({
    serverConnected: true,
    showManualRetry: false,
    hasPairedDevice: true,
    agentOnline: false,
  });
  assert.equal(agentOffline.state, 'agent_offline');
  assert.equal(agentOffline.label, 'Agent ngoại tuyến');
  assert.equal(agentOffline.showRetry, false);

  const reconnecting = deriveConnectionStatus({
    serverConnected: false,
    showManualRetry: false,
    hasPairedDevice: true,
    agentOnline: false,
  });
  assert.equal(reconnecting.state, 'reconnecting');
  assert.equal(reconnecting.label, 'Đang kết nối lại…');
  assert.equal(reconnecting.showRetry, false);

  const manualPrompt = deriveConnectionStatus({
    serverConnected: false,
    showManualRetry: true,
    hasPairedDevice: true,
    agentOnline: false,
  });
  assert.equal(manualPrompt.state, 'disconnected');
  assert.equal(manualPrompt.label, 'Mất kết nối máy chủ');
  assert.equal(manualPrompt.showRetry, true);
  assert.match(manualPrompt.detail, /vẫn đang tự động kết nối lại/i);
});

test('SSE reconnect policy never stops after >= 25 failures, caps backoff, applies jitter, and resets on keepalive or manual retry', () => {
  let state = initialReconnectState();
  const delays: number[] = [];

  for (let i = 1; i <= 25; i++) {
    const decision = onReconnectFailure(state, 0.5);
    assert.equal(decision.shouldSchedule, true, `Reconnect must still schedule on failure #${i}`);
    assert.ok(
      decision.delayMs >= RECONNECT_BASE_MS && decision.delayMs <= RECONNECT_MAX_MS,
      `Delay ${decision.delayMs} out of [${RECONNECT_BASE_MS}, ${RECONNECT_MAX_MS}] at failure #${i}`,
    );
    assert.equal(decision.nextState.consecutiveFailures, i);
    assert.equal(decision.nextState.showManualRetry, i >= MANUAL_RETRY_THRESHOLD);
    delays.push(decision.delayMs);
    state = decision.nextState;
  }

  // Progressive growth from early attempts to capped ceiling
  assert.ok(delays[3] > delays[0], 'Backoff should grow across initial consecutive failures');
  assert.ok(delays.every((d) => d <= RECONNECT_MAX_MS));

  // Jitter adds bounded spread without exceeding bounds
  const lowJitter = computeReconnectDelayMs(4, 0);
  const highJitter = computeReconnectDelayMs(4, 1);
  assert.ok(lowJitter < highJitter, 'Jitter should vary scheduled delay');
  assert.ok(lowJitter >= RECONNECT_BASE_MS && highJitter <= RECONNECT_MAX_MS);

  // Keepalive / agent.status / manual "Thử lại ngay" resets failure counter and backoff
  state = onReconnectReset();
  assert.equal(state.consecutiveFailures, 0);
  assert.equal(state.showManualRetry, false);
  const afterReset = onReconnectFailure(state, 0.5);
  assert.equal(afterReset.shouldSchedule, true);
  assert.equal(afterReset.nextState.showManualRetry, false);
  assert.ok(afterReset.delayMs <= Math.round(RECONNECT_BASE_MS * 1.15));
});

test('DeviceFeed wires infinite reconnect policy plus visibilitychange and online wake-ups', () => {
  const feedSource = fs.readFileSync(path.join(jarvisWebSrc, 'core/services/device-feed.ts'), 'utf8');
  assert.match(feedSource, /onReconnectFailure/);
  assert.match(feedSource, /onReconnectReset/);
  assert.match(feedSource, /showManualRetry/);
  assert.match(feedSource, /visibilitychange/);
  assert.match(feedSource, /addEventListener\('online'/);
  assert.equal(/MAX_AUTO_RETRIES|autoRecoveryStopped/.test(feedSource), false);
});

test('command palette builds Vietnamese navigation/chat/ambient items with diacritic-insensitive search and no Windows tools', () => {
  assert.equal(normalizeSearchText('Điều hướng & Thiết bị'), 'dieu huong & thiet bi');

  const items = buildCommandPaletteItems({
    conversations: [
      { id: 'c1', title: 'Mở video nhạc trên YouTube', updatedAt: '2026-12-01T10:00:00Z' },
      { id: 'c2', title: 'Kiểm tra pin máy', updatedAt: '2026-12-01T09:00:00Z' },
    ],
    sections: SETTINGS_SECTIONS,
    colorMode: 'dark',
  });

  const deviceMatches = filterCommandPaletteItems(items, 'thiet bi');
  assert.ok(deviceMatches.some((item) => item.route === '/settings/thiet-bi'));

  const chatMatches = filterCommandPaletteItems(items, 'youtube');
  assert.equal(chatMatches.length, 1);
  assert.equal(chatMatches[0]?.conversationId, 'c1');

  const voiceMatches = filterCommandPaletteItems(items, 'giong noi');
  assert.ok(voiceMatches.some((item) => item.kind === 'start-voice'));
  assert.ok(voiceMatches.some((item) => item.route === '/settings/giong-noi'));

  // Safety boundary: Ctrl+K must never dispatch Windows device tools
  const toolLeak = items.some((item) =>
    /browser_open_url|set_system_volume|open_application|read_file|write_file/.test(
      `${item.id} ${item.kind} ${item.route ?? ''}`,
    ),
  );
  assert.equal(toolLeak, false);
});
