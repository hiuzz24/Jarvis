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

test('ambientSize scales smoothly with composer lines, error, and background notice within exe clamp bounds', () => {
  assert.equal(estimateComposerLines(''), 1);
  assert.equal(estimateComposerLines('a\nb\nc'), 3);
  assert.equal(estimateComposerLines('1\n2\n3\n4\n5\n6'), 4);

  const idleCollapsed = ambientSize('idle');
  const line1 = ambientSize('idle', { composerExpanded: true, composerLines: 1 });
  const line3 = ambientSize('idle', { composerExpanded: true, composerLines: 3 });
  const extremeLines = ambientSize('idle', {
    composerExpanded: true,
    composerLines: 99,
    hasComposerError: true,
    hasBackgroundNotice: true,
  });

  assert.equal(idleCollapsed.height, 154);
  assert.ok(line1.height > idleCollapsed.height);
  assert.ok(line3.height > line1.height);
  assert.ok(extremeLines.height <= AMBIENT_SIZE_LIMITS.maxHeight);
  // Must stay strictly inside exe clamp (w: 180..760, h: 48..460)
  assert.ok(extremeLines.width >= 180 && extremeLines.width <= 760);
  assert.ok(extremeLines.height >= 48 && extremeLines.height <= 460);

  // Waiting approval and cloud consent preserve fixed baseline geometry even if extra flags passed
  assert.deepEqual(
    ambientSize('waiting_approval', { composerExpanded: true, composerLines: 4 }),
    { width: 408, height: 186 },
  );
  assert.deepEqual(
    ambientSize('cloud_consent', { hasBackgroundNotice: true }),
    { width: 408, height: 186 },
  );

  // Hysteresis avoids jitter on tiny width/height deltas within same state
  const stabilized = ambientSize(
    'idle',
    { composerExpanded: true, composerLines: 3 },
    { previous: { width: line3.width, height: line3.height - 4 }, previousState: 'idle', hysteresisPx: 8 },
  );
  assert.equal(stabilized.height, line3.height - 4);
});

test('mergeDesktopPreferences performs one-time free-float migration then respects user choices', () => {
  assert.equal(DEFAULT_AMBIENT_POSITION, 'free-float');
  assert.equal(STORAGE_AMBIENT_POS_VERSION, 'nexa.sentient.ambientPositionVersion');
  assert.equal(AMBIENT_POS_MIGRATION_VERSION, '2');
  assert.equal(normalizeAmbientPosition(null), 'free-float');
  assert.equal(normalizeAmbientPosition('invalid'), 'free-float');
  assert.equal(normalizeAmbientPosition('bottom-right'), 'bottom-right');

  // Initial localStorage migration without version '2' resets stale bottom-center once
  assert.deepEqual(resolveInitialAmbientPosition('bottom-center', null), {
    position: 'free-float',
    migrated: true,
  });
  assert.deepEqual(resolveInitialAmbientPosition('bottom-right', '1'), {
    position: 'free-float',
    migrated: true,
  });
  assert.deepEqual(resolveInitialAmbientPosition('bottom-center', '2'), {
    position: 'bottom-center',
    migrated: false,
  });

  // Unmigrated (v1 / missing version) overrides stale bottom-center in both localStorage & exe snapshot
  const oneTimeReset = mergeDesktopPreferences(
    { keepRunningRaw: null, ambientPositionRaw: 'bottom-center', ambientPositionVersionRaw: null },
    { ambientPosition: 'bottom-center', backgroundOperation: true, keepRunning: true },
  );
  assert.equal(oneTimeReset.keepRunningOnClose, true);
  assert.equal(oneTimeReset.ambientPosition, 'free-float');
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
    'app/features/ambient/ambient-composer.ts',
    'app/features/ambient/ambient-status.ts',
    'app/features/ambient/ambient-voice.ts',
    'app/features/ambient/ambient-approval.ts',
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
  assert.ok(shellSrc.includes('data-ambient-drag-zone'));
  assert.ok(shellSrc.includes('<header class="surface-head" data-ambient-drag-zone>'));
  assert.ok(shellSrc.includes('(pointerdown)="onStagePointerDown($event)"'));

  const composerSrc = readWebRel('app/features/ambient/ambient-composer.ts');
  assert.ok(composerSrc.includes('Nhắn cho NEXA…'));
  assert.ok(composerSrc.includes('data-no-ambient-drag'));
  assert.ok(composerSrc.includes('(mousedown)="$event.stopPropagation()"'));

  const ambientSrc = readWebRel('app/features/ambient/ambient.ts');
  assert.ok(ambientSrc.includes('AMBIENT_BG_NOTICE_TEXT'));
  assert.ok(ambientSrc.includes('[dragEnabled]="state.supportsAmbientDrag()"'));
  assert.ok(ambientSrc.includes('(startDrag)="state.startAmbientDrag()"'));
  assert.ok(ambientSrc.includes("setApprovalSurface('ambient')"));
  assert.ok(ambientSrc.includes('resolveConsentDecision'));
  assert.ok(ambientSrc.includes('this.chatApi.send('));
  assert.equal(
    AMBIENT_BG_NOTICE_TEXT,
    'NEXA tiếp tục chạy nền. Nhấp biểu tượng khay hoặc nút mở rộng để quay lại Workspace',
  );

  // Confirm Rust tray exit item ("Thoát") & custom ambient-drag gateway exist
  const gatewayRs = fs.readFileSync(
    path.join(repoRoot, 'jarvis-desktop/src-tauri/src/gateway.rs'),
    'utf8',
  );
  assert.ok(gatewayRs.includes('"x-jarvis-ambient-drag"'));
  assert.ok(gatewayRs.includes('"ambient-drag"'));
  assert.ok(gatewayRs.includes('StatusCode::CONFLICT'));

  const mainRs = fs.readFileSync(path.join(repoRoot, 'jarvis-desktop/src-tauri/src/main.rs'), 'utf8');
  assert.ok(mainRs.includes('"quit", "Thoát"'));
  assert.ok(mainRs.includes('"quit" => request_exit(app)'));
  assert.ok(mainRs.includes('pub fn can_start_ambient_drag('));
  assert.ok(mainRs.includes('pub fn start_ambient_drag('));
});
