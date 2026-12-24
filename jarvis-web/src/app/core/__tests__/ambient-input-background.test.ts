import assert from 'node:assert/strict';
import fs from 'node:fs';
import { registerHooks } from 'node:module';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

registerHooks({
  resolve(specifier, context, nextResolve) {
    if (
      (specifier.startsWith('.') || specifier.startsWith('file:')) &&
      !/\.[a-z0-9]+$/i.test(specifier)
    ) {
      return nextResolve(`${specifier}.ts`, context);
    }
    return nextResolve(specifier, context);
  },
});

const desktopMod = await import('../desktop/desktop-behavior-model.ts');
const ambientMod = await import('../../features/ambient/ambient-model.ts');

const {
  AMBIENT_BG_NOTICE_TEXT,
  AMBIENT_POS_MIGRATION_VERSION,
  buildDesktopPreferencesPayload,
  DEFAULT_AMBIENT_POSITION,
  mergeDesktopPreferences,
  normalizeAmbientPosition,
  readStorageFlagSafe,
  removeStorageFlagSafe,
  resolveInitialAmbientPosition,
  shouldOpenAmbientOnHide,
  STORAGE_AMBIENT_POS_VERSION,
  writeStorageFlagSafe,
} = desktopMod;

const {
  AMBIENT_SIZE_LIMITS,
  ambientSize,
  canSubmitAmbientText,
  estimateComposerLines,
  evaluateAmbientComposerKeydown,
  shouldStartAmbientDrag,
} = ambientMod;

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const jarvisWebSrc = path.resolve(__dirname, '../../..');
const repoRoot = path.resolve(jarvisWebSrc, '../..');
// An isolated web worktree may target a newer desktop checkout. Check its real sources
// only when explicitly selected; otherwise always enforce the sibling checkout's contract.
const desktopSrc = process.env.NEXA_DESKTOP_SRC ?? path.join(repoRoot, 'jarvis-desktop/src-tauri/src');

function readWebRel(relPath: string): string {
  return fs.readFileSync(path.join(jarvisWebSrc, relPath), 'utf8');
}

test('shouldOpenAmbientOnHide allows only Workspace close-to-background and prevents loops', () => {
  assert.equal(shouldOpenAmbientOnHide(true, true, false, false), true);
  assert.equal(shouldOpenAmbientOnHide(false, true, false, false), false);
  assert.equal(shouldOpenAmbientOnHide(true, false, false, false), false);
  // Anti-loop guards: Ambient already visible, exiting, Ambient route, repeated hide, suppressed, or in-flight
  assert.equal(shouldOpenAmbientOnHide(true, true, true, false), false);
  assert.equal(shouldOpenAmbientOnHide(true, true, false, true), false);
  assert.equal(
    shouldOpenAmbientOnHide(true, true, false, false, { isAmbientRoute: true }),
    false,
  );
  assert.equal(
    shouldOpenAmbientOnHide(true, true, false, false, { alreadyHidden: true }),
    false,
  );
  assert.equal(
    shouldOpenAmbientOnHide(true, true, false, false, { suppressed: true }),
    false,
  );
  assert.equal(
    shouldOpenAmbientOnHide(true, true, false, false, { openingInFlight: true }),
    false,
  );
});

test('evaluateAmbientComposerKeydown blocks IME (isComposing / keyCode 229), empty text, and supports Enter / Shift+Enter / Esc', () => {
  // Vietnamese IME composition must never submit or collapse accidentally
  assert.equal(
    evaluateAmbientComposerKeydown({
      key: 'Enter',
      shiftKey: false,
      isComposing: true,
      draft: 'mở youtube',
      disabled: false,
    }),
    'ignore',
  );
  assert.equal(
    evaluateAmbientComposerKeydown({
      key: 'Enter',
      shiftKey: false,
      isComposing: false,
      keyCode: 229,
      draft: 'mở youtube',
      disabled: false,
    }),
    'ignore',
  );
  assert.equal(
    evaluateAmbientComposerKeydown({
      key: 'Escape',
      shiftKey: false,
      isComposing: true,
      draft: 'đang gõ',
      disabled: false,
    }),
    'ignore',
  );

  // Blank or whitespace-only text cannot submit
  assert.equal(canSubmitAmbientText('', false), false);
  assert.equal(canSubmitAmbientText('   \n\t  ', false), false);
  assert.equal(canSubmitAmbientText('chào NEXA', true), false);
  assert.equal(canSubmitAmbientText('chào NEXA', false), true);
  assert.equal(
    evaluateAmbientComposerKeydown({
      key: 'Enter',
      shiftKey: false,
      isComposing: false,
      draft: '   \n ',
      disabled: false,
    }),
    'ignore',
  );

  // Shift+Enter -> newline; Enter -> submit; Esc -> collapse; disabled/repeat -> ignore submit
  assert.equal(
    evaluateAmbientComposerKeydown({
      key: 'Enter',
      shiftKey: true,
      isComposing: false,
      draft: 'dòng 1',
      disabled: false,
    }),
    'newline',
  );
  assert.equal(
    evaluateAmbientComposerKeydown({
      key: 'Enter',
      shiftKey: false,
      isComposing: false,
      draft: 'mở nhạc nhẹ',
      disabled: false,
    }),
    'submit',
  );
  assert.equal(
    evaluateAmbientComposerKeydown({
      key: 'Enter',
      shiftKey: false,
      isComposing: false,
      repeat: true,
      draft: 'mở nhạc nhẹ',
      disabled: false,
    }),
    'ignore',
  );
  assert.equal(
    evaluateAmbientComposerKeydown({
      key: 'Enter',
      shiftKey: false,
      isComposing: false,
      draft: 'mở nhạc nhẹ',
      disabled: true,
    }),
    'ignore',
  );
  assert.equal(
    evaluateAmbientComposerKeydown({
      key: 'Escape',
      shiftKey: false,
      isComposing: false,
      draft: 'giữ nguyên nháp',
      disabled: false,
    }),
    'collapse',
  );
});

test('measured cards adapt to copy, errors and background notices without changing the orb or panel', () => {
  assert.equal(estimateComposerLines(''), 1);
  assert.equal(estimateComposerLines('a\nb\nc'), 3);
  assert.equal(estimateComposerLines('1\n2\n3\n4\n5\n6'), 4);
  const idle = ambientSize('orb');
  const line1 = ambientSize('card', 78);
  const line3 = ambientSize('card', 116);
  const extreme = ambientSize('card', 1200);
  assert.deepEqual(idle,{width:104,height:104});
  assert.deepEqual(ambientSize('orb',500,line3),idle);
  assert.equal(line1.width, 372);
  assert.ok(line1.height > idle.height);
  assert.ok(line3.height > line1.height);
  assert.equal(extreme.height, AMBIENT_SIZE_LIMITS.maxHeight);
  assert.deepEqual(ambientSize('panel', 42), {width:440,height:620});
  assert.deepEqual(ambientSize('panel', 1200), {width:440,height:620});
  assert.deepEqual(ambientSize('card', 115, line3), line3);
  assert.deepEqual(ambientSize('card', 78, line3), line1);
});

test('mergeDesktopPreferences performs one-time top-center migration then respects user choices', () => {
  assert.equal(DEFAULT_AMBIENT_POSITION, 'top-center');
  assert.equal(STORAGE_AMBIENT_POS_VERSION, 'nexa.sentient.ambientPositionVersion');
  assert.equal(AMBIENT_POS_MIGRATION_VERSION, '3');
  assert.equal(normalizeAmbientPosition(null), 'top-center');
  assert.equal(normalizeAmbientPosition('invalid'), 'top-center');
  assert.equal(normalizeAmbientPosition('bottom-right'), 'bottom-right');

  // Initial localStorage migration without version '2' resets stale bottom-center once
  assert.deepEqual(resolveInitialAmbientPosition('bottom-center', null), {
    position: 'top-center',
    migrated: true,
  });
  assert.deepEqual(resolveInitialAmbientPosition('bottom-right', '1'), {
    position: 'top-center',
    migrated: true,
  });
  assert.deepEqual(resolveInitialAmbientPosition('bottom-center', '3'), {
    position: 'bottom-center',
    migrated: false,
  });

  assert.deepEqual(resolveInitialAmbientPosition('free-float','2'), {position:'top-center',migrated:true});
  assert.equal(normalizeAmbientPosition('top-center'),'top-center');

  // Unmigrated (v1 / missing version) overrides stale bottom-center in both localStorage & exe snapshot
  const oneTimeReset = mergeDesktopPreferences(
    { keepRunningRaw: null, ambientPositionRaw: 'bottom-center', ambientPositionVersionRaw: null },
    { ambientPosition: 'bottom-center', backgroundOperation: true, keepRunning: true },
  );
  assert.equal(oneTimeReset.keepRunningOnClose, true);
  assert.equal(oneTimeReset.ambientPosition, 'top-center');
  assert.equal(oneTimeReset.migratedAmbientPosition, true);
  assert.equal(oneTimeReset.shouldSyncToExe, true);

  // Explicit saved local/remote choices AFTER version '2' are respected
  const userChoseRightAndOff = mergeDesktopPreferences(
    {
      keepRunningRaw: 'false',
      ambientPositionRaw: 'bottom-center',
      ambientPositionVersionRaw: AMBIENT_POS_MIGRATION_VERSION,
    },
    { ambientPosition: 'free-float', backgroundOperation: true },
  );
  assert.equal(userChoseRightAndOff.keepRunningOnClose, false);
  assert.equal(userChoseRightAndOff.ambientPosition, 'bottom-center');
  assert.equal(userChoseRightAndOff.migratedAmbientPosition, false);

  const remotePart2BottomCenter = mergeDesktopPreferences(
    {
      keepRunningRaw: null,
      ambientPositionRaw: null,
      ambientPositionVersionRaw: AMBIENT_POS_MIGRATION_VERSION,
    },
    { ambientPosition: 'bottom-center', backgroundOperation: false, keepRunning: false },
  );
  assert.equal(remotePart2BottomCenter.keepRunningOnClose, false);
  assert.equal(remotePart2BottomCenter.ambientPosition, 'bottom-center');
  assert.equal(remotePart2BottomCenter.shouldSyncToExe, false);
  assert.equal(remotePart2BottomCenter.migratedAmbientPosition, false);

  const payload = buildDesktopPreferencesPayload({
    theme: 'ethereal',
    motion: 'auto',
    ambientPosition: 'free-float',
    alwaysListeningOptIn: false,
    keepRunningOnClose: true,
  });
  assert.equal(payload.backgroundOperation, true);
  assert.equal(payload.keepRunning, true);
  assert.equal(payload.ambientPosition, 'free-float');
});

test('legacy Desktop uses a fixed position and defers the free-float migration', () => {
  const local = { keepRunningRaw: null, ambientPositionRaw: 'free-float', ambientPositionVersionRaw: null };
  const remote = { ambientPosition: 'free-float', backgroundOperation: true, keepRunning: true };
  const legacy = mergeDesktopPreferences(local, remote, false);
  assert.equal(legacy.ambientPosition, 'bottom-center');
  assert.equal(legacy.migratedAmbientPosition, false);
  assert.equal(legacy.shouldSyncToExe, true);
  assert.equal(mergeDesktopPreferences({ ...local, ambientPositionRaw: 'bottom-right' }, remote, false).ambientPosition, 'bottom-right');
  assert.equal(mergeDesktopPreferences(local, remote, true).migratedAmbientPosition, true);
});

test('shouldStartAmbientDrag gates strictly on support, primary mouse/pen button, drag zone, controls, and selection', () => {
  const base = {
    supported: true,
    defaultPrevented: false,
    button: 0,
    buttons: 1,
    pointerType: 'mouse',
    isPrimary: true,
    inDragZone: true,
    inInteractiveControl: false,
    hasTextSelection: false,
  };
  assert.equal(shouldStartAmbientDrag(base), true);
  assert.equal(shouldStartAmbientDrag({ ...base, pointerType: 'pen' }), true);
  assert.equal(shouldStartAmbientDrag({ ...base, supported: false }), false);
  assert.equal(shouldStartAmbientDrag({ ...base, defaultPrevented: true }), false);
  assert.equal(shouldStartAmbientDrag({ ...base, button: 2, buttons: 2 }), false);
  assert.equal(shouldStartAmbientDrag({ ...base, button: 1, buttons: 4 }), false);
  assert.equal(shouldStartAmbientDrag({ ...base, buttons: 0 }), false);
  assert.equal(shouldStartAmbientDrag({ ...base, isPrimary: false }), false);
  assert.equal(shouldStartAmbientDrag({ ...base, pointerType: 'touch' }), false);
  assert.equal(shouldStartAmbientDrag({ ...base, inDragZone: false }), false);
  assert.equal(shouldStartAmbientDrag({ ...base, inInteractiveControl: true }), false);
  assert.equal(shouldStartAmbientDrag({ ...base, hasTextSelection: true }), false);
});

test('storage helpers safely handle throwing storage without crashing', () => {
  const throwingStorage = {
    getItem(): string | null {
      throw new Error('denied');
    },
    setItem(): void {
      throw new Error('quota');
    },
    removeItem(): void {
      throw new Error('denied');
    },
  };
  assert.equal(readStorageFlagSafe(throwingStorage, 'k'), null);
  assert.equal(writeStorageFlagSafe(throwingStorage, 'k', 'v'), false);
  assert.equal(removeStorageFlagSafe(throwingStorage, 'k'), false);
});

test('structural checks: mic decoupled, drag regions safe on controls, tray quit verified, pure models clean', () => {
  const desktopModelSrc = readWebRel('app/core/desktop/desktop-behavior-model.ts');
  assert.ok(!desktopModelSrc.includes('@angular/'));
  assert.ok(!/\b(window|document|requestAnimationFrame)\b/.test(desktopModelSrc));
  assert.ok(!/\benum\s+/.test(desktopModelSrc));

  const voiceSrc = readWebRel('app/core/services/voice-session-service.ts');
  assert.equal(voiceSrc.includes('setBackgroundOperation'), false);

  const settingsGeneralSrc = readWebRel('app/features/settings/sections/settings-general.ts');
  assert.ok(settingsGeneralSrc.includes('Tiếp tục chạy nền khi đóng Workspace'));
  assert.ok(settingsGeneralSrc.includes('Thoát NEXA'));
  assert.ok(settingsGeneralSrc.includes('window.confirm'));
  assert.ok(settingsGeneralSrc.includes('exitDesktop()'));
  assert.ok(settingsGeneralSrc.includes('Giữa đáy'));
  assert.ok(settingsGeneralSrc.includes('Góc phải đáy'));
  assert.ok(settingsGeneralSrc.includes('Tự do (kéo thả, nhớ vị trí)'));

  const ambientFiles = [
    'app/features/ambient/ambient.ts',
    'app/features/ambient/ambient-shell.ts',
    'app/shared/ui/nexa-composer.ts',
    'app/features/ambient/liquid-orb.ts',
    'app/features/ambient/ambient-status.ts',
    'app/features/ambient/ambient-voice.ts',
    'app/features/tools/approval-card.ts',
  ];
  const interactiveDragRegex = /<(?:button|textarea|input|a|select)\b[^>]*\b(?:data-tauri-drag-region|data-ambient-drag-zone)\b/i;
  for (const rel of ambientFiles) {
    const src = readWebRel(rel);
    assert.equal(
      src.includes('data-tauri-drag-region'),
      false,
      `${rel} must replace data-tauri-drag-region with data-ambient-drag-zone`,
    );
    assert.equal(
      interactiveDragRegex.test(src),
      false,
      `Interactive element in ${rel} must NEVER carry drag attributes`,
    );
  }

  const shellSrc = readWebRel('app/features/ambient/ambient-shell.ts');
  assert.ok(shellSrc.includes('shouldStartAmbientDrag('));
  assert.ok(shellSrc.includes('(pointerdown)="press($event)"'));
  assert.ok(shellSrc.includes('isDrag(dx, dy)'));
  assert.ok(shellSrc.includes('this.state.startAmbientDrag()'));
  assert.match(shellSrc, /<nexa-orb[^>]+\(pointerdown\)/);
  const composerSrc = readWebRel('app/shared/ui/nexa-composer.ts');
  assert.ok(composerSrc.includes('evaluateAmbientComposerKeydown'));
  assert.ok(!composerSrc.includes('startAmbientDrag'));
  const ambientSrc = readWebRel('app/features/dashboard/dashboard.ts');
  assert.ok(ambientSrc.includes('resolveConsentDecision'));
  assert.ok(ambientSrc.includes('this.chatApi.send('));
  const workspace = readWebRel('app/core/services/workspace-state.ts');
  assert.ok(workspace.includes("setApprovalSurface('workspace')"));
  assert.ok(shellSrc.includes('this.state.supportsAmbientDrag()'));
  assert.equal(
    AMBIENT_BG_NOTICE_TEXT,
    'NEXA tiếp tục chạy nền. Nhấp biểu tượng khay hoặc nút mở rộng để quay lại Workspace',
  );

  // Confirm Rust tray exit item ("Thoát") & custom ambient-drag gateway exist
  const gatewayRs = fs.readFileSync(
    path.join(desktopSrc, 'gateway.rs'),
    'utf8',
  );
  assert.ok(gatewayRs.includes('"x-jarvis-ambient-drag"'));
  assert.ok(gatewayRs.includes('"ambient-drag"'));
  assert.ok(gatewayRs.includes('StatusCode::CONFLICT'));

  const mainRs = fs.readFileSync(path.join(desktopSrc, 'main.rs'), 'utf8');
  assert.ok(mainRs.includes('"quit", "Thoát NEXA"'));
  assert.ok(mainRs.includes('"toggle", "Hiện / Ẩn NEXA (Ctrl+Space)"'));
  assert.ok(mainRs.includes('toggle_tray_popover'));
  assert.ok(mainRs.includes('.show_menu_on_left_click(false)'));
  assert.ok(gatewayRs.includes('"exit" => return StatusCode::FORBIDDEN'));
  assert.ok(mainRs.includes('"quit" => request_exit(app)'));
  assert.ok(mainRs.includes('pub fn can_start_ambient_drag('));
  assert.ok(mainRs.includes('pub fn start_ambient_drag('));
});

