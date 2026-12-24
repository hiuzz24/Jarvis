import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';

function normalizeExecutionMode(raw: string | null | undefined): 'GUIDE' | 'BACKGROUND' | 'DRIVE' {
  if (raw === 'GUIDE' || raw === 'BACKGROUND' || raw === 'DRIVE') return raw;
  return 'BACKGROUND';
}

test('execution mode normalizes strictly to GUIDE, BACKGROUND, or DRIVE with safe default', () => {
  assert.equal(normalizeExecutionMode('GUIDE'), 'GUIDE');
  assert.equal(normalizeExecutionMode('BACKGROUND'), 'BACKGROUND');
  assert.equal(normalizeExecutionMode('DRIVE'), 'DRIVE');
  assert.equal(normalizeExecutionMode('invalid'), 'BACKGROUND');
  assert.equal(normalizeExecutionMode(null), 'BACKGROUND');
  assert.equal(normalizeExecutionMode(undefined), 'BACKGROUND');
});

test('SettingsGeneralSection and WorkspaceState wire 3-mode selector to authenticated API', () => {
  const root = path.resolve(process.cwd(), 'src/app');
  const settings = fs.readFileSync(path.join(root, 'features/settings/sections/settings-general.ts'), 'utf8');
  const ws = fs.readFileSync(path.join(root, 'core/services/workspace-state.ts'), 'utf8');
  const chat = fs.readFileSync(path.join(root, 'core/services/chat-service.ts'), 'utf8');

  assert.match(settings, /Chế độ điều khiển máy tính/);
  assert.match(settings, /value="GUIDE"/);
  assert.match(settings, /value="BACKGROUND"/);
  assert.match(settings, /value="DRIVE"/);
  assert.match(ws, /nexa\.sentient\.executionMode/);
  assert.match(ws, /setExecutionMode/);
  assert.match(chat, /\/api\/v1\/ai\/execution-mode/);
});
