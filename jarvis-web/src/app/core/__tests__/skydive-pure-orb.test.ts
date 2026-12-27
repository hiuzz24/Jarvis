import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildCirclePath,
  buildCurvedArrowPath,
  computeDockSnap,
  EMPTY_OVERLAY_SCENE,
  formatCleanNoteText,
  humanizeApprovalSummary,
  isDoubleEscape,
  needsFirstTimeCloudConsent,
  reduceOverlayScene,
} from '../skydive/skydive-model.ts';

test('top-edge dock snap splits viewport into left / center / right thirds', () => {
  assert.equal(computeDockSnap(120, 1280), 'left');
  assert.equal(computeDockSnap(421, 1280), 'left');
  assert.equal(computeDockSnap(640, 1280), 'center');
  assert.equal(computeDockSnap(860, 1280), 'right');
  assert.equal(computeDockSnap(1250, 1280), 'right');
  assert.equal(computeDockSnap(Number.NaN, 1280), 'center');
  assert.equal(computeDockSnap(100, 0), 'center');
});

test('double-Esc emergency stop triggers strictly inside the 600ms window', () => {
  assert.equal(isDoubleEscape(500, null), false);
  assert.equal(isDoubleEscape(500, 0), false);
  assert.equal(isDoubleEscape(1400, 1000), true);
  assert.equal(isDoubleEscape(1599, 1000), true);
  assert.equal(isDoubleEscape(1600, 1000), false);
  assert.equal(isDoubleEscape(1999, 1000), false);
  assert.equal(isDoubleEscape(2000, 1000), false);
  assert.equal(isDoubleEscape(3000, 1000), false);
  assert.equal(isDoubleEscape(900, 1000), false);
});

test('formatCleanNoteText strips verbose technical boilerplate and JSON/stacktraces', () => {
  assert.equal(
    formatCleanNoteText('Kết quả Agent đã xác minh 1/1 bước. Đã mở YouTube trên Brave.'),
    'Đã mở YouTube trên Brave.',
  );
  assert.equal(
    formatCleanNoteText('Đã xác minh bước Disk usage. Ổ D còn 173 GiB trống.'),
    'Ổ D còn 173 GiB trống.',
  );
  assert.equal(
    formatCleanNoteText('Đây là mục Cài đặt nâng cao. {"status":"OK","refs":[]}'),
    'Đây là mục Cài đặt nâng cao.',
  );
  assert.equal(
    formatCleanNoteText('```java\nNullPointerException: boom\n```\nChưa thể mở trang.'),
    'Chưa thể mở trang.',
  );
});

test('humanizeApprovalSummary returns concise Vietnamese copy without raw jargon', () => {
  assert.equal(
    humanizeApprovalSummary('delete_file', { path: 'D:/drafts/legacy-1095' }),
    'Xác nhận thao tác tệp: D:/drafts/legacy-1095?',
  );
  assert.equal(humanizeApprovalSummary('lock_screen'), 'Khóa màn hình Windows ngay?');
  assert.equal(humanizeApprovalSummary('send_email', { to: 'a@b.com' }), 'Gửi nội dung tới a@b.com?');
});

test('cloud-consent appears only once on first setup or ASK mode', () => {
  assert.equal(needsFirstTimeCloudConsent([], 'deepseek', false), true);
  assert.equal(needsFirstTimeCloudConsent([{ provider: 'deepseek', mode: 'ASK' }], 'deepseek', false), true);
  assert.equal(needsFirstTimeCloudConsent([{ provider: 'deepseek', mode: 'ALWAYS' }], 'deepseek', false), false);
  assert.equal(needsFirstTimeCloudConsent([{ provider: 'deepseek', mode: 'ASK' }], 'deepseek', true), false);
});

test('overlay reducer supports single note dismiss, 3 theme switches, STALE cursor, and clear all', () => {
  let scene = EMPTY_OVERLAY_SCENE;
  scene = reduceOverlayScene(scene, {
    type: 'SHOW_ANNOTATION',
    shape: { id: 'c1', kind: 'circle', x: 320, y: 240, w: 96, h: 32 },
    note: { id: 'n1', x: 420, y: 220, text: 'Kết quả Agent đã xác minh 1/1 bước. Mục nâng cao.', theme: 'light' },
  });
  assert.equal(scene.shapes.length, 1);
  assert.equal(scene.notes.length, 1);
  assert.equal(scene.notes[0].text, 'Kết quả Agent đã xác minh 1/1 bước. Mục nâng cao.');
  assert.equal(formatCleanNoteText(scene.notes[0].text), 'Mục nâng cao.');
  assert.equal(scene.notes[0].theme, 'light');

  scene = reduceOverlayScene(scene, { type: 'SET_NOTE_THEME', id: 'n1', theme: 'amber' });
  assert.equal(scene.notes[0].theme, 'amber');

  scene = reduceOverlayScene(scene, { type: 'SET_NOTE_THEME', id: 'n1', theme: 'dark' });
  assert.equal(scene.notes[0].theme, 'dark');

  scene = reduceOverlayScene(scene, { type: 'MOVE_CURSOR', x: 500, y: 300, clicking: true });
  assert.equal(scene.cursor.visible, true);
  assert.equal(scene.cursor.stale, false);

  scene = reduceOverlayScene(scene, { type: 'MARK_STALE' });
  assert.equal(scene.cursor.visible, false);
  assert.equal(scene.cursor.stale, true);
  assert.equal(scene.shapes.length, 0);

  scene = reduceOverlayScene(scene, { type: 'DISMISS_NOTE', id: 'n1' });
  assert.equal(scene.notes.length, 0);

  scene = reduceOverlayScene(scene, {
    type: 'SHOW_NOTE',
    note: { id: 'n2', x: 100, y: 100, text: 'Xin chào', theme: 'light' },
  });
  scene = reduceOverlayScene(scene, { type: 'CLEAR_ALL' });
  assert.deepEqual(scene, EMPTY_OVERLAY_SCENE);
});

test('SVG path builders emit valid draw commands for circle and curved arrow', () => {
  const c = buildCirclePath(200, 150, 56, 22);
  assert.match(c, /^M .* C .* C .* C /);
  const a = buildCurvedArrowPath(240, 150, 320, 170);
  assert.match(a.shaft, /^M .* Q /);
  assert.match(a.head, /^M .* L .* L /);
});
