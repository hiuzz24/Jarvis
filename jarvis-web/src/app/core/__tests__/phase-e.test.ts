import assert from 'node:assert/strict';
import crypto from 'node:crypto';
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

const poseMod = await import('../../shared/chibi/chibi-pose.ts');
const animatorMod = await import('../../shared/chibi/chibi-animator.ts');

const {
  ALL_CHIBI_AVATAR_STATES,
  ALL_CHIBI_EFFECTS,
  ALL_CHIBI_MOODS,
  CHIBI_GESTURE_DURATIONS,
  CHIBI_POSE_BOUNDS,
  clampPose,
  mapStateToChibiBehavior,
  staticPose,
} = poseMod;

const {
  CHIBI_DEFAULT_SEED,
  CHIBI_MAX_DT_SECONDS,
  ChibiAnimator,
} = animatorMod;

type ChibiPose = import('../../shared/chibi/chibi-pose.ts').ChibiPose;
type ChibiGesture = import('../../shared/chibi/chibi-pose.ts').ChibiGesture;

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const jarvisWebSrc = path.resolve(__dirname, '../../..');
const chibiAssetsDir = path.join(jarvisWebSrc, 'assets/chibi');

function readRel(relPath: string): string {
  return fs.readFileSync(path.join(jarvisWebSrc, relPath), 'utf8');
}

function assertPoseInBounds(pose: ChibiPose, context: string): void {
  const numericChecks: Array<[keyof typeof CHIBI_POSE_BOUNDS, number]> = [
    ['floatY', pose.floatY],
    ['tiltDeg', pose.tiltDeg],
    ['stretchY', pose.stretchY],
    ['squashX', pose.squashX],
    ['blink', pose.blink],
    ['gazeX', pose.gazeX],
    ['gazeY', pose.gazeY],
    ['glow', pose.glow],
    ['effectPhase', pose.effectPhase],
  ];
  for (const [key, val] of numericChecks) {
    const { min, max } = CHIBI_POSE_BOUNDS[key];
    assert.ok(Number.isFinite(val), `${context}: ${key} must be finite, got ${val}`);
    assert.ok(
      val >= min && val <= max,
      `${context}: ${key}=${val} out of bounds [${min}, ${max}]`,
    );
  }
  assert.ok(
    ALL_CHIBI_EFFECTS.includes(pose.effect),
    `${context}: unexpected effect "${pose.effect}"`,
  );
}

test('all 9 moods and all gestures stay strictly within clamped pose bounds over 30s at dt=0.01s', () => {
  const animator = new ChibiAnimator({ seed: CHIBI_DEFAULT_SEED });

  for (const mood of ALL_CHIBI_MOODS) {
    animator.setMood(mood);
    for (let i = 0; i < 3000; i += 1) {
      const audioLevel = mood === 'Happy' ? (i % 100) / 99 : null;
      const pose = animator.step(0.01, { audioLevel });
      assertPoseInBounds(pose, `mood=${mood} step=${i}`);
    }
  }

  const gestures = Object.keys(CHIBI_GESTURE_DURATIONS) as ChibiGesture[];
  for (const gesture of gestures) {
    animator.setMood('Idle');
    animator.playGesture(gesture);
    for (let i = 0; i < 300; i += 1) {
      assertPoseInBounds(animator.step(0.01), `gesture=${gesture} step=${i}`);
    }
  }

  // Edge / non-finite audio levels & dt inputs must clamp safely without NaN.
  animator.setState('speaking');
  for (const rawAudio of [null, undefined, 0, 0.5, 1, -3, 99, Number.NaN, Number.POSITIVE_INFINITY]) {
    for (const rawDt of [-1, 0, 0.01, 5, Number.NaN, Number.POSITIVE_INFINITY]) {
      const pose = animator.step(rawDt, { audioLevel: rawAudio as number | null });
      assertPoseInBounds(pose, `speaking audio=${String(rawAudio)} dt=${String(rawDt)}`);
    }
  }

  const extremeClamped = clampPose({
    floatY: Number.NaN,
    tiltDeg: 999,
    stretchY: Number.POSITIVE_INFINITY,
    squashX: -5,
    blink: 4,
    gazeX: -10,
    gazeY: Number.NEGATIVE_INFINITY,
    glow: 2,
    effect: 'sparkles',
    effectPhase: -1,
  });
  assertPoseInBounds(extremeClamped, 'clampPose extreme');
});

test('animator is deterministic for identical seeds and diverges across distinct seeds', () => {
  const runSequence = (seed: number) => {
    const anim = new ChibiAnimator({ seed, initialState: 'idle' });
    const trace: ChibiPose[] = [];
    const checkpoints: Record<number, (typeof ALL_CHIBI_AVATAR_STATES)[number]> = {
      500: 'thinking',
      1500: 'executing',
      2200: 'speaking',
      3100: 'completion',
    };
    for (let i = 0; i < 4000; i += 1) {
      if (checkpoints[i]) {
        anim.setState(checkpoints[i]);
      }
      trace.push(anim.step(0.01, { audioLevel: i % 3 === 0 ? 0.65 : 0.25 }));
    }
    return trace;
  };

  const traceA1 = runSequence(13579);
  const traceA2 = runSequence(13579);
  assert.deepEqual(traceA1, traceA2);

  const traceB = runSequence(987654);
  const blinkOrGazeDiffs = traceA1.filter(
    (p, idx) =>
      Math.abs(p.blink - traceB[idx].blink) > 0.05 ||
      Math.abs(p.gazeX - traceB[idx].gazeX) > 0.05,
  );
  assert.ok(blinkOrGazeDiffs.length > 0, 'Different seeds should diverge in blink/gaze timing');
});

test('setMood cancels any active gesture immediately and gestures expire at exact durations', () => {
  const anim = new ChibiAnimator({ seed: 42, initialMood: 'Idle' });
  anim.playGesture('Celebrate');
  anim.step(0.2);
  assert.equal(anim.getActiveGesture(), 'Celebrate');

  anim.setMood('Working');
  assert.equal(anim.getActiveGesture(), 'none');

  // Verify fixed duration lifecycle for every non-none gesture.
  for (const [gesture, duration] of Object.entries(CHIBI_GESTURE_DURATIONS) as Array<
    [ChibiGesture, number]
  >) {
    if (gesture === 'none') continue;
    anim.setMood('Idle');
    anim.playGesture(gesture);
    assert.equal(anim.getActiveGesture(), gesture);

    const beforeEndSteps = Math.floor((duration - 0.05) / 0.01);
    for (let i = 0; i < beforeEndSteps; i += 1) {
      anim.step(0.01);
    }
    assert.equal(
      anim.getActiveGesture(),
      gesture,
      `${gesture} must still be active before ${duration}s`,
    );

    for (let i = 0; i < 10; i += 1) {
      anim.step(0.01);
    }
    assert.equal(
      anim.getActiveGesture(),
      'none',
      `${gesture} must finish after ${duration}s`,
    );
  }
});

test('staticPose provides a distinct valid pose for every mood and reduced motion stays frozen', () => {
  const signatures = new Set<string>();
  for (const mood of ALL_CHIBI_MOODS) {
    const pose = staticPose(mood);
    assertPoseInBounds(pose, `staticPose(${mood})`);
    const sig = [
      pose.floatY.toFixed(2),
      pose.tiltDeg.toFixed(2),
      pose.stretchY.toFixed(3),
      pose.blink.toFixed(2),
      pose.gazeX.toFixed(2),
      pose.effect,
    ].join('|');
    signatures.add(sig);
  }
  assert.equal(
    signatures.size,
    ALL_CHIBI_MOODS.length,
    'Every mood must have a distinct staticPose for prefers-reduced-motion',
  );

  const anim = new ChibiAnimator({ seed: 7, initialState: 'completion' });
  const frozen1 = anim.step(0.05, { reducedMotion: true });
  const frozen2 = anim.step(0.05, { reducedMotion: true });
  assert.deepEqual(frozen1, staticPose('Celebrating', 'sparkles'));
  assert.deepEqual(frozen1, frozen2);
});

test('all 14 ChibiAvatarState values map accurately (including first-idle wave and hidden pause)', () => {
  assert.equal(ALL_CHIBI_AVATAR_STATES.length, 14);

  const anim = new ChibiAnimator({ seed: 101 });

  // First idle waves once.
  anim.setState('idle');
  assert.equal(anim.getMood(), 'Idle');
  assert.equal(anim.getActiveGesture(), 'Wave');
  assert.equal(anim.getLastPose().effect, 'none');

  // Calling same state is idempotent; returning to idle a second time does not wave again.
  anim.setState('thinking');
  assert.equal(anim.getMood(), 'Thinking');
  assert.equal(anim.getActiveGesture(), 'none');
  assert.equal(anim.getLastPose().effect, 'dots');

  anim.setState('idle');
  assert.equal(anim.getMood(), 'Idle');
  assert.equal(anim.getActiveGesture(), 'none');

  // Starting in non-idle ('offline') still preserves first-time Wave upon first 'idle'.
  const offlineFirst = new ChibiAnimator({ seed: 102 });
  offlineFirst.setState('offline');
  assert.equal(offlineFirst.getActiveGesture(), 'Yawn');
  offlineFirst.setState('idle');
  assert.equal(offlineFirst.getActiveGesture(), 'Wave');
  offlineFirst.setState('thinking');
  offlineFirst.setState('idle');
  assert.equal(offlineFirst.getActiveGesture(), 'none');

  // Verify the remaining state mappings explicitly.
  const expectations: Array<{
    state: (typeof ALL_CHIBI_AVATAR_STATES)[number];
    mood: string | null;
    gesture: string;
    effect: string;
    paused: boolean;
  }> = [
    { state: 'awakening', mood: 'Attentive', gesture: 'Hop', effect: 'none', paused: false },
    { state: 'listening', mood: 'Attentive', gesture: 'none', effect: 'none', paused: false },
    { state: 'executing', mood: 'Working', gesture: 'none', effect: 'sparks', paused: false },
    {
      state: 'waiting_approval',
      mood: 'Curious',
      gesture: 'Tilt',
      effect: 'alert',
      paused: false,
    },
    {
      state: 'cloud_consent',
      mood: 'Curious',
      gesture: 'Tilt',
      effect: 'alert',
      paused: false,
    },
    { state: 'speaking', mood: 'Happy', gesture: 'none', effect: 'none', paused: false },
    {
      state: 'completion',
      mood: 'Celebrating',
      gesture: 'Celebrate',
      effect: 'sparkles',
      paused: false,
    },
    { state: 'partial', mood: 'Curious', gesture: 'LightSigh', effect: 'sweat', paused: false },
    { state: 'error', mood: 'Sad', gesture: 'Sigh', effect: 'none', paused: false },
    { state: 'cancelled', mood: 'Idle', gesture: 'none', effect: 'none', paused: false },
    { state: 'offline', mood: 'Sleepy', gesture: 'Yawn', effect: 'zzz', paused: false },
    { state: 'hidden', mood: null, gesture: 'none', effect: 'none', paused: true },
  ];

  for (const exp of expectations) {
    const mapped = mapStateToChibiBehavior(exp.state, false);
    assert.equal(mapped.mood, exp.mood, `${exp.state} mood`);
    assert.equal(mapped.entryGesture, exp.gesture, `${exp.state} entryGesture`);
    assert.equal(mapped.effect, exp.effect, `${exp.state} effect`);
    assert.equal(mapped.paused, exp.paused, `${exp.state} paused`);

    anim.setState(exp.state);
    assert.equal(anim.isPaused(), exp.paused, `animator paused for ${exp.state}`);
    assert.equal(anim.getActiveGesture(), exp.gesture, `animator gesture for ${exp.state}`);
  }

  // When hidden, step() freezes pose without advancing.
  const frozenHidden = anim.getLastPose();
  assert.deepEqual(anim.step(0.05), frozenHidden);

  // Speaking responds to audioLevel.
  anim.setState('speaking');
  const quiet = anim.step(0.1, { audioLevel: 0.05 });
  const loud = anim.step(0.1, { audioLevel: 0.95 });
  assert.ok(loud.glow > quiet.glow, 'Loud speech should raise glow');
  assert.ok(loud.floatY < quiet.floatY, 'Loud speech should lift chibi slightly');
});

test('blink timing, double-blink probability, gaze smoothing, and dt<=0.1s clamp behave as specified', () => {
  const anim = new ChibiAnimator({ seed: 2026, initialMood: 'Idle' });
  let prevBlinking = false;
  let pulseStartS = 0;
  const onsets: number[] = [];
  const durations: number[] = [];
  let simTime = 0;

  for (let i = 0; i < 30000; i += 1) {
    const pose = anim.step(0.01);
    simTime = (i + 1) * 0.01;
    const isBlinking = pose.blink > 0.08;
    if (isBlinking && !prevBlinking) {
      pulseStartS = simTime;
      onsets.push(simTime);
    } else if (!isBlinking && prevBlinking) {
      durations.push(simTime - pulseStartS);
    }
    prevBlinking = isBlinking;
  }

  let doubleBlinks = 0;
  const primaryIntervals: number[] = [];
  for (let i = 1; i < onsets.length; i += 1) {
    const gap = onsets[i] - onsets[i - 1];
    if (gap < 0.45) {
      doubleBlinks += 1;
    } else {
      primaryIntervals.push(gap);
    }
  }

  const meanInterval =
    primaryIntervals.reduce((acc, v) => acc + v, 0) / primaryIntervals.length;
  const meanDuration = durations.reduce((acc, v) => acc + v, 0) / durations.length;

  assert.ok(primaryIntervals.length >= 45, `Expected >=45 primary blinks in 300s, got ${primaryIntervals.length}`);
  assert.ok(meanInterval >= 2.2 && meanInterval <= 5.5, `Mean blink interval ${meanInterval}s outside [2.2, 5.5]`);
  assert.ok(meanDuration >= 0.11 && meanDuration <= 0.19, `Mean blink duration ${meanDuration}s outside [0.11, 0.19]`);
  assert.ok(doubleBlinks >= 2, `Expected double blinks in 300s (~14%), got ${doubleBlinks}`);

  // Verify dt clamp <= CHIBI_MAX_DT_SECONDS (0.1s).
  const clampedAnim1 = new ChibiAnimator({ seed: 55, initialMood: 'Curious' });
  const clampedAnim2 = new ChibiAnimator({ seed: 55, initialMood: 'Curious' });
  assert.deepEqual(clampedAnim1.step(2.5), clampedAnim2.step(CHIBI_MAX_DT_SECONDS));

  // Verify smooth gaze pursuit (no discontinuous teleport when target switches).
  const gazeAnim = new ChibiAnimator({ seed: 123, initialMood: 'Curious' });
  let maxDeltaGazeX = 0;
  let prevGazeX = gazeAnim.getLastPose().gazeX;
  for (let i = 0; i < 1200; i += 1) {
    const pose = gazeAnim.step(0.01);
    maxDeltaGazeX = Math.max(maxDeltaGazeX, Math.abs(pose.gazeX - prevGazeX));
    prevGazeX = pose.gazeX;
  }
  assert.ok(maxDeltaGazeX < 0.2, `Expected smooth gaze pursuit, saw max jump ${maxDeltaGazeX}`);
});

test('manifest keeps original images unmodified, adds normalized eye rig, and modules keep Phase E architecture invariants', () => {
  const manifestRaw = fs.readFileSync(path.join(chibiAssetsDir, 'nexa-chibi-manifest.json'), 'utf8');
  const manifest = JSON.parse(manifestRaw);

  // Original PNG and WebP files must remain bit-for-bit identical to manifest hashes.
  for (const key of ['originalPng', 'transparentPng', 'runtimeWebp'] as const) {
    const meta = manifest.assets[key];
    const fileBuf = fs.readFileSync(path.join(chibiAssetsDir, meta.file));
    const digest = crypto.createHash('sha256').update(fileBuf).digest('hex').toUpperCase();
    assert.equal(digest, meta.sha256, `Asset ${meta.file} was modified unexpectedly`);
  }

  assert.ok(manifest.eyes && manifest.layeredSchema);
  for (const side of ['left', 'right'] as const) {
    const norm = manifest.eyes[side].norm;
    for (const v of [norm.x, norm.y, norm.width, norm.height, norm.cx, norm.cy]) {
      assert.ok(v > 0 && v < 1, `${side}.norm coordinate must be in (0, 1): ${v}`);
    }
  }
  assert.ok(manifest.layeredSchema.slots.includes('eyes'));

  // Pure TypeScript invariant for chibi-pose & chibi-animator.
  const poseSrc = readRel('app/shared/chibi/chibi-pose.ts');
  const animSrc = readRel('app/shared/chibi/chibi-animator.ts');
  for (const [name, src] of [
    ['chibi-pose.ts', poseSrc],
    ['chibi-animator.ts', animSrc],
  ]) {
    assert.ok(!src.includes('@angular/'), `${name} must not import @angular/*`);
    assert.ok(!/\b(window|document|requestAnimationFrame)\b/.test(src), `${name} must not use DOM APIs`);
    assert.ok(!/\bMath\.random\b/.test(src), `${name} must use seeded RNG, not Math.random`);
    assert.ok(!/\benum\s+/.test(src), `${name} must not use TypeScript enum`);
  }

  // Renderer invariants on chibi-avatar.ts and audioLevel wiring on ambient.ts.
  const avatarSrc = readRel('app/shared/chibi-avatar.ts');
  assert.ok(avatarSrc.includes('runOutsideAngular'));
  assert.ok(avatarSrc.includes('CHIBI_MAX_FPS = 30'));
  assert.ok(avatarSrc.includes('heightPx = input<number>(146)'));
  assert.ok(avatarSrc.includes("'layered'"));
  assert.ok(avatarSrc.includes('chibi-stage') && avatarSrc.includes('chibi-sprite') && avatarSrc.includes('chibi-img'));
  assert.ok(avatarSrc.includes('staticPose'));
  assert.ok(avatarSrc.includes('visibilitychange') && avatarSrc.includes('document.hidden'));
  assert.ok(avatarSrc.includes('forced-colors: active'));

  const ambientSrc = readRel('app/features/ambient/ambient.ts');
  assert.ok(ambientSrc.includes('[audioLevel]="state.audioLevel()"'));
});
