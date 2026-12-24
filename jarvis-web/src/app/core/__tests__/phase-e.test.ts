import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { approvalShortcut, commandEdge } from '../design/command-surface.ts';

const src = fileURLToPath(new URL('../../../', import.meta.url));
const read = (relative: string) => fs.readFileSync(path.join(src, relative), 'utf8');
const key = {
  key: 'y', altKey: true, shiftKey: false, ctrlKey: false, metaKey: false,
  repeat: false, isComposing: false, defaultPrevented: false,
};

test('the five edges follow actual activity, including optimistic sends and cloud consent', () => {
  for (const resting of ['idle', 'hidden', 'offline', 'cancelled', 'error', 'completion', 'partial']) {
    assert.equal(commandEdge(resting), 'ready');
  }
  assert.equal(commandEdge('listening'), 'listening');
  assert.equal(commandEdge('thinking'), 'thinking');
  assert.equal(commandEdge('idle', false, true), 'thinking');
  assert.equal(commandEdge('waiting_approval'), 'approval');
  assert.equal(commandEdge('cloud_consent'), 'approval');
  assert.equal(commandEdge('executing'), 'executing');
  assert.equal(commandEdge('speaking'), 'executing');
});

test('decision priority cannot be hidden by a running step or simultaneous send', () => {
  for (const state of ['executing', 'thinking', 'listening', 'idle', 'offline']) {
    assert.equal(commandEdge(state, true, true), 'approval');
  }
  assert.equal(commandEdge('executing', false, true), 'executing');
  assert.equal(commandEdge('listening', false, true), 'listening');
});

test('only deliberate, focused, one-shot Alt+Y and Alt+N decisions can be emitted', () => {
  assert.equal(approvalShortcut(key, true), true);
  assert.equal(approvalShortcut({ ...key, key: 'N' }, true), false);
  assert.equal(approvalShortcut(key, false), null);
  for (const flag of ['repeat', 'isComposing', 'defaultPrevented', 'ctrlKey', 'metaKey', 'shiftKey']) {
    assert.equal(approvalShortcut({ ...key, [flag]: true }, true), null);
  }
  for (const value of ['', 'Enter', 'Escape', 't', ' ']) {
    assert.equal(approvalShortcut({ ...key, key: value }, true), null);
  }
  assert.equal(approvalShortcut({ ...key, altKey: false }, true), null);
});

test('approval keyboard handlers are card-local, stale-safe and never grant persistent trust', () => {
  assert.equal(fs.existsSync(path.join(src, 'app/features/ambient/ambient-approval.ts')), false);
  for (const file of ['tools/approval-card']) {
    const card = read('app/features/' + file + '.ts');
    assert.match(card, /\(keydown\)="onDecisionKey\(\$event\)"/);
    assert.doesNotMatch(card, /document:keydown|window:keydown/);
    assert.match(card, /document\.activeElement/);
    assert.match(card, /focusedRequestId === (?:item|request)\.id/);
    assert.match(card, /!this\.busy\(\) && !this\.countdown\(\)\.expired/);
    assert.match(card, /approvalShortcut\(event/);
    assert.match(card, /if \(allow === null\) return/);
  }
  const dock = read('app/features/tools/approval-card.ts');
  assert.match(dock, /target\.isContentEditable/);
  assert.match(dock, /!this\.collapsed\(\)/);
});

test('the live conversation has one composer, one approval dock and one cloud consent card', () => {
  const page = read('app/features/dashboard/dashboard.html');
  for (const tag of ['nexa-composer', 'nexa-approval-card', 'nexa-consent-card']) {
    assert.equal(page.split('<' + tag).length - 1, 1);
  }
  assert.ok(page.indexOf('<nexa-approval-card') < page.indexOf('<nexa-composer'));
  assert.match(page, /\(stopRequest\)="stopActiveTurn\(\)"/);
  assert.match(page, /\[edge\]="edge\(\)"/);
  assert.match(page, /WAITING_USER/);
  assert.match(page, /PRIVATE/);
  assert.match(read('app/shared/task-summary.ts'), /class="step-timeline" role="list"/);
});

test('reduced motion, high contrast, and static ready glass remain available without scripts', () => {
  const css = read('styles.scss');
  assert.match(css, /--edge-anim: none;/);
  for (const active of ['listening', 'thinking', 'approval', 'executing']) {
    assert.ok(css.includes("[data-edge='" + active + "']"));
  }
  assert.match(css, /@media \(prefers-reduced-motion: reduce\)[\s\S]*animation-iteration-count: 1 !important/);
  assert.match(css, /data-reduced-motion='true'[\s\S]*animation-iteration-count: 1 !important/);
  assert.match(css, /@media \(forced-colors: active\)[\s\S]*\.nx-edge::after \{ display: none/);
});

test('the old character, artwork and fixed navigation are absent from the application', () => {
  for (const file of [
    'app/shared/chibi-avatar.ts', 'app/shared/chibi/chibi-pose.ts', 'app/shared/chibi/chibi-animator.ts',
    'app/shared/silk-entity.ts', 'app/layout/owner-sidebar.ts', 'assets/chibi/nexa-chibi-manifest.json',
    'assets/chibi/nexa-chibi-original.png', 'assets/chibi/nexa-chibi-transparent.png', 'assets/chibi/nexa-chibi.webp',
  ]) assert.equal(fs.existsSync(path.join(src, file)), false, file);

  for (const file of fs.readdirSync(src, { recursive: true, encoding: 'utf8' })) {
    if (!/\.(ts|html|scss|js)$/.test(file) || file.includes('__tests__')) continue;
    assert.doesNotMatch(read(file), /chibi|silk-entity|nx-sidebar|owner-sidebar/i, file);
  }
});
