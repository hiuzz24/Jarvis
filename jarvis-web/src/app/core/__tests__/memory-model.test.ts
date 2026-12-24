import assert from 'node:assert/strict';
import { test } from 'node:test';

import { MEMORY_KINDS, memoryKindLabel, memoryStatusText, validateMemoryText } from '../settings/memory-model.ts';
import { normalizeSettingsSection, SETTINGS_SECTIONS } from '../navigation/nexa-routes.ts';
import { filterSettingsSearch } from '../settings/settings-model.ts';

test('validateMemoryText normalizes spaces and rejects empty, long, control and secret text', () => {
  assert.deepEqual(validateMemoryText('  Dự án   chính  là NEXA '), { ok: true, text: 'Dự án chính là NEXA' });
  for (const bad of ['', '   ', 'x'.repeat(201), 'a\u0007b', 'password: hunter2', 'token=abc123456789', 'Bearer abcdef123456', 'sk-abcdefgh12345678']) {
    assert.equal(validateMemoryText(bad).ok, false, bad);
  }
  assert.equal(validateMemoryText('x'.repeat(200)).ok, true);
});

test('kinds have Vietnamese labels and unknown kinds fall back to a note', () => {
  assert.deepEqual(MEMORY_KINDS.map((k) => k.id), ['PROJECT', 'HABIT', 'ADDRESS', 'NOTE', 'APP', 'ALIAS', 'PREFERENCE']);
  assert.equal(memoryKindLabel('PROJECT'), 'Dự án');
  assert.equal(memoryKindLabel('???'), 'Ghi chú');
});

test('status text tells the truth about what is sent to the cloud', () => {
  assert.match(memoryStatusText(null), /Đang tải/);
  assert.match(memoryStatusText({ enabled: false, limit: 50, items: [] }), /đang tắt/);
  assert.match(memoryStatusText({ enabled: true, limit: 50, items: [] }), /Chưa có gì/);
  const many = Array.from({ length: 12 }, (_, i) => ({ id: String(i), kind: 'NOTE' as const, content: 'x', updatedAt: '' }));
  const text = memoryStatusText({ enabled: true, limit: 50, items: many });
  assert.match(text, /tối đa 8 mục/);
  assert.match(text, /12\/50/);
  assert.match(text, /đám mây/);
});

test('the memory section is routable and searchable', () => {
  assert.equal(normalizeSettingsSection('bo-nho'), 'bo-nho');
  assert.equal(normalizeSettingsSection('memory'), 'bo-nho');
  assert.ok(SETTINGS_SECTIONS.some((s) => s.id === 'bo-nho'));
  assert.ok(filterSettingsSearch('ghi nho').matchedSections.includes('bo-nho'));
});
