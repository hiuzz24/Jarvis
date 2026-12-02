import assert from 'node:assert/strict';
import fs from 'node:fs';
import { registerHooks } from 'node:module';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

// Allow Node 24 native TS execution to resolve extensionless relative imports used by Angular.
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

const waveformMod = await import('../../shared/talk-waveform-model.ts');
const ambientMod = await import('../../features/ambient/ambient-model.ts');

const {
  computeWaveformBars,
  shouldFreezeWaveform,
  smoothWaveformLevel,
  TALK_WAVEFORM_DEFAULT_BARS,
  TALK_WAVEFORM_MAX_DT_S,
  targetWaveformAmplitude,
} = waveformMod;

const {
  AMBIENT_BASE_SIZES,
  AMBIENT_SIZE_LIMITS,
  ambientBadgeLabel,
  ambientSize,
  formatAmbientApprovalMeta,
  formatAmbientErrorMessage,
  formatAmbientOutcomeHeadline,
  formatAmbientPartialMessage,
  sanitizeAmbientText,
} = ambientMod;

type AmbientSurfaceState = import('../../features/ambient/ambient-model.ts').AmbientSurfaceState;

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const jarvisWebSrc = path.resolve(__dirname, '../../..');

function readRel(relPath: string): string {
  return fs.readFileSync(path.join(jarvisWebSrc, relPath), 'utf8');
}

function approx(actual: number, expected: number, eps = 1e-6, msg = ''): void {
  assert.ok(
    Math.abs(actual - expected) <= eps,
    `${msg ? `${msg}: ` : ''}expected ~${expected}, got ${actual}`,
  );
}

test('targetWaveformAmplitude implements exact formulas for L=0, 0.5, 1, null across modes', () => {
  // idle = 0.05 regardless of L/t
  approx(targetWaveformAmplitude('idle', 0, 0), 0.05);
  approx(targetWaveformAmplitude('idle', 1, 10), 0.05);
  approx(targetWaveformAmplitude('idle', null, 5), 0.05);

  // thinking = 0.16 + 0.10 * (0.5 + 0.5 * sin(1.6 * t))
  approx(targetWaveformAmplitude('thinking', null, 0), 0.21);
  approx(targetWaveformAmplitude('thinking', 1, Math.PI / 3.2), 0.26);
  approx(targetWaveformAmplitude('thinking', 0, (3 * Math.PI) / 3.2), 0.16);

  // listening without speech: 0.30 + 0.65 * L
  approx(targetWaveformAmplitude('listening', 0, 0, false), 0.3);
  approx(targetWaveformAmplitude('listening', 0.5, 0, false), 0.625);
  approx(targetWaveformAmplitude('listening', 1, 0, false), 0.95);
  approx(targetWaveformAmplitude('listening', null, 0, false), 0.3);

  // listening with speech: 0.55 + 0.45 * L
  approx(targetWaveformAmplitude('listening', 0, 0, true), 0.55);
  approx(targetWaveformAmplitude('listening', 0.5, 0, true), 0.775);
  approx(targetWaveformAmplitude('listening', 1, 0, true), 1.0);
  approx(targetWaveformAmplitude('listening', null, 0, true), 0.55);

  // speaking with explicit level: 0.25 + 0.75 * L
  approx(targetWaveformAmplitude('speaking', 0, 0), 0.25);
  approx(targetWaveformAmplitude('speaking', 0.5, 0), 0.625);
  approx(targetWaveformAmplitude('speaking', 1, 0), 1.0);

  // speaking without level (null): 0.70 * (0.55 + 0.45 * |sin(5 * t)|)
  approx(targetWaveformAmplitude('speaking', null, 0), 0.385);
  approx(targetWaveformAmplitude('speaking', null, Math.PI / 10), 0.7);
  approx(targetWaveformAmplitude('speaking', Number.NaN, Math.PI / 10), 0.7);

  // Out-of-range inputs clamp cleanly into [0, 1].
  approx(targetWaveformAmplitude('speaking', 5, 0), 1.0);
  approx(targetWaveformAmplitude('listening', -2, 0, false), 0.3);
});

test('smoothWaveformLevel uses faster attack than release, clamps dt<=0.1s, and freezes bars accurately', () => {
  const rose = smoothWaveformLevel(0.1, 0.9, 0.03);
  const dropped = smoothWaveformLevel(0.9, 0.1, 0.03);
  const riseGain = rose - 0.1;
  const dropLoss = 0.9 - dropped;
  assert.ok(riseGain > dropLoss, `Expected attack (${riseGain}) > release (${dropLoss})`);

  // dt clamped to TALK_WAVEFORM_MAX_DT_S (0.1s)
  approx(
    smoothWaveformLevel(0.2, 1.0, 2.5),
    smoothWaveformLevel(0.2, 1.0, TALK_WAVEFORM_MAX_DT_S),
  );
  approx(smoothWaveformLevel(0.4, 1.0, -1), 0.4);

  // Bar heights bounded in [0.12, 1] and static when frozen
  const barsFrozenA = computeWaveformBars(0.6, 0.1, TALK_WAVEFORM_DEFAULT_BARS, true);
  const barsFrozenB = computeWaveformBars(0.6, 5.4, TALK_WAVEFORM_DEFAULT_BARS, true);
  assert.equal(barsFrozenA.length, TALK_WAVEFORM_DEFAULT_BARS);
  assert.deepEqual(barsFrozenA, barsFrozenB);
  for (const h of computeWaveformBars(0.95, 1.23, 14, false)) {
    assert.ok(Number.isFinite(h) && h >= 0.12 && h <= 1.0);
  }

  // Freeze rules: idle, reduced, paused, or document hidden
  assert.equal(shouldFreezeWaveform('idle', false, false, false), true);
  assert.equal(shouldFreezeWaveform('speaking', true, false, false), true);
  assert.equal(shouldFreezeWaveform('listening', false, true, false), true);
  assert.equal(shouldFreezeWaveform('speaking', false, false, true), true);
  assert.equal(shouldFreezeWaveform('listening', false, false, false), false);
  assert.equal(shouldFreezeWaveform('speaking', false, false, false), false);
});

test('ambientSize preserves 11B defaults, clamps bounds, and prevents continuous jitter within a state', () => {
  // Default 11B measurements
  assert.deepEqual(ambientSize('idle'), { width: 384, height: 154 });
  assert.deepEqual(ambientSize('listening'), { width: 384, height: 154 });
  assert.deepEqual(ambientSize('speaking'), { width: 384, height: 154 });
  assert.deepEqual(ambientSize('partial'), { width: 384, height: 162 });
  assert.deepEqual(ambientSize('waiting_approval'), { width: 408, height: 186 });
  assert.deepEqual(ambientSize('cloud_consent'), { width: 408, height: 186 });

  // Long transcript expands cleanly
  assert.deepEqual(ambientSize('listening', { copyLength: 110 }), { width: 408, height: 172 });
  assert.deepEqual(ambientSize('speaking', { copyLength: 180 }), { width: 408, height: 184 });

  // Extreme metrics clamp strictly within AMBIENT_SIZE_LIMITS
  const extreme = ambientSize('waiting_approval', {
    copyLength: 9999,
    subcopyLength: 9999,
    hasError: true,
    pendingQueueCount: 25,
  });
  assert.ok(
    extreme.width >= AMBIENT_SIZE_LIMITS.minWidth &&
      extreme.width <= AMBIENT_SIZE_LIMITS.maxWidth &&
      extreme.height >= AMBIENT_SIZE_LIMITS.minHeight &&
      extreme.height <= AMBIENT_SIZE_LIMITS.maxHeight,
  );

  // Hysteresis avoids bounce on minor transcript flicker in same state
  const first = ambientSize('waiting_approval', { copyLength: 40 });
  const tinyGrow = ambientSize(
    'waiting_approval',
    { copyLength: 50, pendingQueueCount: 2 },
    { previous: first, previousState: 'waiting_approval', hysteresisPx: 10 },
  );
  assert.deepEqual(tinyGrow, first);

  // Small shrink after long transcript resists rapid bounce inside same state
  const expanded = ambientSize('partial', { copyLength: 120 });
  assert.equal(expanded.height, 176);
  const slightShrink = ambientSize(
    'partial',
    { copyLength: 20 },
    { previous: expanded, previousState: 'partial', hysteresisPx: 8 },
  );
  assert.equal(slightShrink.height, 176);

  // Transition to a different state switches directly to new state's baseline
  const switched = ambientSize(
    'idle',
    { copyLength: 0 },
    { previous: AMBIENT_BASE_SIZES.waiting_approval, previousState: 'waiting_approval' },
  );
  assert.deepEqual(switched, { width: 384, height: 154 });
});

test('ambient-model strips raw JSON, PIDs, toolCode, and UPPER_SNAKE_CASE error codes', () => {
  assert.equal(sanitizeAmbientText('{"launchPid":123}', 'Đã hoàn tất'), 'Đã hoàn tất');
  assert.equal(
    sanitizeAmbientText('Đã mở tab (PLAYBACK_NOT_VERIFIED) PID=4412', 'Fallback'),
    'Đã mở tab',
  );
  assert.equal(
    formatAmbientPartialMessage('Mở video thành công nhưng PLAYBACK_NOT_VERIFIED'),
    'Đã mở nhưng chưa xác minh được video đang phát.',
  );
  assert.equal(
    formatAmbientErrorMessage('PROVIDER_TIMEOUT {"code":504}'),
    'Không thể hoàn tất yêu cầu vừa rồi. Vui lòng thử lại.',
  );
  assert.equal(
    formatAmbientOutcomeHeadline({ toolCode: 'browser_open_in', hasLaunchPid: true }),
    'Đã gửi liên kết tới trình duyệt',
  );
  assert.equal(
    formatAmbientOutcomeHeadline({ applicationName: 'Notepad' }),
    'Đã mở Notepad',
  );

  const meta = formatAmbientApprovalMeta({
    deviceName: 'DESKTOP-MAIN',
    riskLevel: 'LOW',
    countdownLabel: 'Còn 1 phút 30 giây',
    queueCount: 2,
  });
  assert.ok(meta.includes('DESKTOP-MAIN'));
  assert.ok(meta.includes('Rủi ro thấp'));
  assert.ok(meta.includes('Còn 1 phút 30 giây'));
  assert.ok(meta.includes('Còn 2 chờ duyệt'));
  assert.ok(!/browser_open_in|PID/i.test(meta));

  const states: AmbientSurfaceState[] = [
    'idle',
    'listening',
    'thinking',
    'executing',
    'speaking',
    'completion',
    'partial',
    'waiting_approval',
    'cloud_consent',
    'cancelled',
    'error',
    'offline',
    'hidden',
  ];
  for (const st of states) {
    assert.ok(ambientBadgeLabel(st, true).length > 0);
  }
  assert.equal(ambientBadgeLabel('offline', false), 'Chưa kết nối máy chủ');
  assert.equal(ambientBadgeLabel('offline', true), 'Agent ngoại tuyến');
});

test('Ambient split architecture preserves Chibi bindings, 11B shell invariants, tokens, and pure modules', () => {
  const waveModel = readRel('app/shared/talk-waveform-model.ts');
  const ambModel = readRel('app/features/ambient/ambient-model.ts');
  for (const [name, src] of [
    ['talk-waveform-model.ts', waveModel],
    ['ambient-model.ts', ambModel],
  ]) {
    assert.ok(!src.includes('@angular/'), `${name} must not import @angular/*`);
    assert.ok(!/\b(window|document|requestAnimationFrame)\b/.test(src), `${name} must not use DOM APIs`);
    assert.ok(!/\benum\s+/.test(src), `${name} must not use TypeScript enum`);
  }

  const waveformSrc = readRel('app/shared/talk-waveform.ts');
  assert.ok(waveformSrc.includes('runOutsideAngular'));
  assert.ok(waveformSrc.includes('TALK_WAVEFORM_MAX_FPS'));
  assert.ok(waveformSrc.includes('shouldFreezeWaveform'));
  assert.ok(waveformSrc.includes('forced-colors: active'));

  const ambientSrc = readRel('app/features/ambient/ambient.ts');
  assert.ok(ambientSrc.includes('AmbientShellComponent'));
  assert.ok(ambientSrc.includes('AmbientStatusComponent'));
  assert.ok(ambientSrc.includes('AmbientVoiceComponent'));
  assert.ok(ambientSrc.includes('AmbientApprovalComponent'));
  assert.ok(ambientSrc.includes('ambientSize('));

  const shellSrc = readRel('app/features/ambient/ambient-shell.ts');
  assert.ok(shellSrc.includes('nexa-chibi-avatar'));
  assert.ok(shellSrc.includes('[paused]="avatarPaused()"'));
  assert.ok(shellSrc.includes('[audioLevel]="audioLevel()"'));
  assert.ok(shellSrc.includes('background-color: var(--nx-bg-raised);'));
  assert.ok(shellSrc.includes('aria-label="Đóng Ambient"'));

  const voiceSrc = readRel('app/features/ambient/ambient-voice.ts');
  assert.ok(voiceSrc.includes('nexa-talk-waveform'));
  assert.ok(voiceSrc.includes("state() === 'speaking'"));

  const approvalSrc = readRel('app/features/ambient/ambient-approval.ts');
  assert.ok(approvalSrc.includes('describeApprovalIntent'));
  assert.ok(approvalSrc.includes('formatApprovalCountdown'));
  assert.ok(!approvalSrc.includes('req.toolCode'));
  const denyIdx = approvalSrc.indexOf('Từ chối');
  const allowIdx = approvalSrc.indexOf('Cho phép');
  assert.ok(denyIdx > 0 && allowIdx > denyIdx, 'Dismiss action must precede primary action');
});
