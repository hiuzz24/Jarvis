import assert from 'node:assert/strict';
import test from 'node:test';
import { NoteLifetimes, layoutNote, movedNote, notePreview } from '../skydive/overlay-lifecycle.ts';
import { formatCleanNoteText, reduceOverlayScene, EMPTY_OVERLAY_SCENE } from '../skydive/skydive-model.ts';
const note = { id: 'reply-1', x: 12, y: 78, text: 'Đã nhập nội dung. Chưa xác minh gửi thành công. Bạn có thể xem chi tiết.', theme: 'light' as const, expiresAt: 7000 };

test('brief preview keeps whole Vietnamese sentences and full detail without 220-character loss', () => {
  assert.deepEqual(notePreview(note.text), { summary: 'Đã nhập nội dung. Chưa xác minh gửi thành công.', hasDetails: true });
  const full = 'Nội dung có dấu và emoji 🧑‍💻 '.repeat(30) + 'đến cuối.';
  assert.equal(formatCleanNoteText(full), full);
  assert.equal(notePreview(full).summary, full);
});
test('expiry survives repeated native state and expired notes do not reappear', () => {
  const clock = new NoteLifetimes();
  assert.equal(clock.accept([note], 0).length, 1);
  assert.equal(clock.accept([note], 6900).length, 1);
  assert.equal(clock.accept([note], 7000).length, 0);
  assert.equal(clock.accept([note], 8000).length, 0);
  assert.equal(clock.accept([{ ...note, expiresAt: 15000 }], 8000).length, 1);
});
test('hover/details pause preserves remaining reading time rather than hiding while reading', () => {
  const clock = new NoteLifetimes();
  clock.accept([note], 0); clock.pause(note, 6000);
  assert.equal(clock.accept([note], 25000).length, 1);
  clock.resume(note, 25000);
  assert.equal(clock.accept([note], 25999).length, 1);
  assert.equal(clock.accept([note], 26000).length, 0);
});
test('legacy note without expiry gets one deadline, not a new timeout on every update', () => {
  const clock = new NoteLifetimes(), old = { ...note, expiresAt: undefined };
  clock.accept([old], 0);
  assert.equal(clock.accept([old], 30000).length, 0);
  clock.dismiss(note);
  assert.equal(clock.accept([note], 0).length, 0);
});
test('reply replaces previous reply while spatial annotations remain; layout fits narrow viewport', () => {
  let scene = reduceOverlayScene(EMPTY_OVERLAY_SCENE, { type: 'SHOW_NOTE', note });
  scene = reduceOverlayScene(scene, { type: 'SHOW_NOTE', note: { ...note, id: 'hint-1' } });
  scene = reduceOverlayScene(scene, { type: 'SHOW_NOTE', note: { ...note, id: 'reply-2' } });
  assert.deepEqual(scene.notes.map((n) => n.id), ['hint-1', 'reply-2']);
  const box = layoutNote({ ...note, placement: 'top-center' }, 320, 240);
  assert.equal(box.x, 16);
  assert.ok(box.y + box.maxHeight <= 224);
  const edge = layoutNote({ ...note, x: 5000, y: 5000 }, 800, 600);
  assert.ok(edge.x + 360 <= 784); assert.ok(edge.y + edge.maxHeight <= 584);
});

test('a reply opens beside the Orb, and a dragged one keeps its place on any monitor', () => {
  const reply = { ...note, placement: 'top-center' as const }, size = { w: 200, h: 60 };
  const top = layoutNote(reply, 1920, 1080, { size, orb: { x: 1700, y: 12, w: 144, h: 72 } });
  assert.deepEqual([top.x, top.y], [1672, 94]);
  const low = layoutNote(reply, 1920, 1080, { size, orb: { x: 0, y: 990, w: 144, h: 72 } });
  assert.deepEqual([low.x, low.y], [16, 920]);
  const moved = movedNote(1704, 1004, size, 1920, 1080);
  assert.deepEqual(moved, { x: 1, y: 1 });
  const other = layoutNote(reply, 1280, 720, { size, moved });
  assert.deepEqual([other.x, other.y], [1064, 644]);
  const longer = layoutNote(reply, 1280, 720, { size: { w: 200, h: 400 }, moved });
  assert.deepEqual([longer.y, longer.maxHeight], [304, 688]);
  assert.deepEqual(movedNote(-50, 9999, size, 1920, 1080), { x: 0, y: 1 });
});

test('explicit reply brief is shown intact while every detail remains available', () => {
  const brief = 'Chưa quan sát màn hình. Bạn muốn chỉnh ở ứng dụng nào?';
  const details = brief + '\n\n' + 'Chi tiết cần giữ nguyên. '.repeat(80);
  assert.deepEqual(notePreview(details, brief), { summary: brief, hasDetails: true });
  const scene = reduceOverlayScene(EMPTY_OVERLAY_SCENE, { type: 'SHOW_NOTE', note: { ...note, text: details, brief } });
  assert.equal(scene.notes[0].text, details.trim());
  assert.equal(scene.notes[0].brief, brief);
});
