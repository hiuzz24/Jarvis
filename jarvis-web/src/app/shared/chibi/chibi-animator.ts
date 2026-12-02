import type {
  ChibiAvatarState,
  ChibiEffect,
  ChibiGesture,
  ChibiMood,
  ChibiPose,
} from './chibi-pose';
import {
  CHIBI_GESTURE_DURATIONS,
  clampNumber,
  clampPose,
  mapStateToChibiBehavior,
  NEUTRAL_POSE,
  smoothstep,
  smoothstep01,
  staticPose,
} from './chibi-pose';

export const CHIBI_MAX_DT_SECONDS = 0.1;
export const CHIBI_DEFAULT_SEED = 0x4e455841;

export const CHIBI_MOOD_PERIODS: Readonly<Record<ChibiMood, number>> = {
  Idle: 4.0,
  Thinking: 5.0,
  Working: 0.95,
  Curious: 3.2,
  Happy: 2.2,
  Celebrating: 1.6,
  Sad: 4.6,
  Sleepy: 5.4,
  Attentive: 2.4,
};

export const CHIBI_BLINK_CONFIG = {
  durationS: 0.16,
  minIntervalS: 2.2,
  maxIntervalS: 5.5,
  doubleBlinkChance: 0.14,
  doubleBlinkGapS: 0.11,
} as const;

export const CHIBI_GLANCE_CONFIG = {
  minIntervalS: 3.0,
  maxIntervalS: 8.0,
  minHoldS: 0.7,
  maxHoldS: 1.9,
  gazeSmoothingRate: 9.0,
} as const;

const DEFAULT_MOOD_EFFECT: Readonly<Record<ChibiMood, ChibiEffect>> = {
  Idle: 'none',
  Curious: 'alert',
  Thinking: 'dots',
  Working: 'sparks',
  Happy: 'none',
  Celebrating: 'sparkles',
  Sad: 'none',
  Sleepy: 'zzz',
  Attentive: 'none',
};

const EFFECT_PERIODS: Readonly<Record<ChibiEffect, number>> = {
  none: 1.0,
  dots: 1.5,
  sparks: 0.95,
  sparkles: 1.4,
  alert: 1.6,
  sweat: 1.8,
  zzz: 2.6,
};

/** Deterministic mulberry32 PRNG yielding numbers in [0, 1). */
export function createSeededRng(seed: number): () => number {
  let state = (Number.isFinite(seed) ? Math.trunc(seed) : CHIBI_DEFAULT_SEED) >>> 0;
  if (state === 0) state = CHIBI_DEFAULT_SEED;
  return () => {
    state = (state + 0x6d2b79f5) | 0;
    let t = Math.imul(state ^ (state >>> 15), 1 | state);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

export interface ChibiAnimatorOptions {
  readonly seed?: number;
  readonly initialMood?: ChibiMood;
  readonly initialState?: ChibiAvatarState;
}

export interface ChibiSetMoodOptions {
  readonly effect?: ChibiEffect;
  readonly followAudioLevel?: boolean;
}

export interface ChibiStepOptions {
  readonly audioLevel?: number | null;
  readonly reducedMotion?: boolean;
}

interface GestureDelta {
  floatY: number;
  tiltDeg: number;
  stretchY: number;
  squashX: number;
  blink: number;
  glow: number;
}

function triangleWave01(elapsed: number, period: number): number {
  if (period <= 0) return 0;
  const u = ((elapsed % period) + period) % period / period;
  return u < 0.5 ? u * 2 : 2 - u * 2;
}

export class ChibiAnimator {
  private readonly rng: () => number;
  private mood: ChibiMood;
  private state: ChibiAvatarState | null = null;
  private effect: ChibiEffect;
  private followAudioLevel: boolean;
  private paused = false;
  private hasWelcomedIdle = false;

  private moodElapsed = 0;
  private activeGesture: ChibiGesture = 'none';
  private gestureElapsed = 0;

  private smoothedAudio = 0;

  private blinkCountdown: number;
  private blinkActive = false;
  private blinkTimer = 0;
  private pendingSecondBlink = false;
  private doubleBlinkDelay = 0;

  private glanceCountdown: number;
  private glanceHoldRemaining = 0;
  private gazeTargetX = 0;
  private gazeTargetY = 0;
  private gazeX = 0;
  private gazeY = 0;

  private lastPose: ChibiPose = NEUTRAL_POSE;

  constructor(options: ChibiAnimatorOptions = {}) {
    this.rng = createSeededRng(options.seed ?? CHIBI_DEFAULT_SEED);
    this.mood = options.initialMood ?? 'Idle';
    this.effect = DEFAULT_MOOD_EFFECT[this.mood];
    this.followAudioLevel = this.mood === 'Happy';
    this.blinkCountdown = this.nextBlinkDelay();
    this.glanceCountdown = this.nextGlanceDelay();

    if (options.initialState !== undefined) {
      this.setState(options.initialState);
    } else {
      this.lastPose = this.evaluatePose(0, null, 0);
    }
  }

  getMood(): ChibiMood {
    return this.mood;
  }

  getState(): ChibiAvatarState | null {
    return this.state;
  }

  getActiveGesture(): ChibiGesture {
    return this.activeGesture;
  }

  isPaused(): boolean {
    return this.paused;
  }

  getLastPose(): ChibiPose {
    return this.lastPose;
  }

  /** Transitions to a mood and cancels any running one-shot gesture. */
  setMood(mood: ChibiMood, options: ChibiSetMoodOptions = {}): void {
    this.mood = mood;
    this.moodElapsed = 0;
    this.activeGesture = 'none';
    this.gestureElapsed = 0;
    this.paused = false;
    this.effect = options.effect ?? DEFAULT_MOOD_EFFECT[mood];
    this.followAudioLevel = options.followAudioLevel ?? mood === 'Happy';
    if (!this.followAudioLevel) {
      this.smoothedAudio = 0;
    }
    this.lastPose = this.evaluatePose(0, null, 0);
  }

  playGesture(gesture: ChibiGesture): void {
    if (this.paused || gesture === 'none' || CHIBI_GESTURE_DURATIONS[gesture] <= 0) {
      this.activeGesture = 'none';
      this.gestureElapsed = 0;
      return;
    }
    this.activeGesture = gesture;
    this.gestureElapsed = 0;
  }

  setState(nextState: ChibiAvatarState): void {
    if (this.state === nextState) {
      return;
    }
    const isFirstIdle = nextState === 'idle' && !this.hasWelcomedIdle;
    const behavior = mapStateToChibiBehavior(nextState, isFirstIdle);
    this.state = nextState;

    if (nextState === 'idle') {
      this.hasWelcomedIdle = true;
    }

    if (behavior.paused || behavior.mood === null) {
      this.paused = true;
      this.activeGesture = 'none';
      this.gestureElapsed = 0;
      this.effect = 'none';
      this.followAudioLevel = false;
      this.smoothedAudio = 0;
      this.lastPose = clampPose({
        floatY: this.lastPose.floatY,
        tiltDeg: this.lastPose.tiltDeg,
        stretchY: this.lastPose.stretchY,
        squashX: this.lastPose.squashX,
        blink: this.lastPose.blink,
        gazeX: this.lastPose.gazeX,
        gazeY: this.lastPose.gazeY,
        glow: 0,
        effect: 'none',
        effectPhase: 0,
      });
      return;
    }

    this.state = null;
    this.setMood(behavior.mood, {
      effect: behavior.effect,
      followAudioLevel: behavior.followAudioLevel,
    });
    this.state = nextState;
    if (behavior.entryGesture !== 'none') {
      this.playGesture(behavior.entryGesture);
    }
    this.lastPose = this.evaluatePose(0, null, 0);
  }

  staticPose(): ChibiPose {
    if (this.paused) {
      return staticPose(this.mood, 'none');
    }
    return staticPose(this.mood, this.effect);
  }

  step(dtSeconds: number, options: ChibiStepOptions = {}): ChibiPose {
    if (options.reducedMotion) {
      const reduced = this.staticPose();
      this.lastPose = reduced;
      return reduced;
    }

    if (this.paused) {
      return this.lastPose;
    }

    const dt =
      Number.isFinite(dtSeconds) && dtSeconds > 0
        ? Math.min(dtSeconds, CHIBI_MAX_DT_SECONDS)
        : 0;

    if (dt > 0) {
      this.moodElapsed += dt;
      this.advanceGesture(dt);
      this.advanceAudio(dt, options.audioLevel ?? null);
      this.advanceBlink(dt);
      this.advanceGlance(dt);
    } else if (options.audioLevel !== undefined) {
      this.advanceAudio(0, options.audioLevel ?? null);
    }

    const pose = this.evaluatePose(dt, options.audioLevel ?? null, this.currentBlinkAmount());
    this.lastPose = pose;
    return pose;
  }

  private advanceGesture(dt: number): void {
    if (this.activeGesture === 'none') return;
    const duration = CHIBI_GESTURE_DURATIONS[this.activeGesture];
    if (duration <= 0) {
      this.activeGesture = 'none';
      this.gestureElapsed = 0;
      return;
    }
    this.gestureElapsed += dt;
    if (this.gestureElapsed >= duration) {
      this.activeGesture = 'none';
      this.gestureElapsed = 0;
    }
  }

  private advanceAudio(dt: number, rawLevel: number | null): void {
    if (!this.followAudioLevel) {
      this.smoothedAudio = 0;
      return;
    }
    let target: number;
    if (rawLevel !== null && Number.isFinite(rawLevel)) {
      target = clampNumber(rawLevel, 0, 1, 0);
    } else {
      // Rhythmic speaking envelope when no live microphone/TTS level analyzer is active.
      target = 0.7 * (0.55 + 0.45 * Math.abs(Math.sin(5 * this.moodElapsed)));
    }
    if (dt <= 0) {
      this.smoothedAudio = target;
      return;
    }
    const alpha = 1 - Math.exp(-dt * 14);
    this.smoothedAudio += (target - this.smoothedAudio) * alpha;
  }

  private advanceBlink(dt: number): void {
    if (this.blinkActive) {
      this.blinkTimer += dt;
      if (this.blinkTimer >= CHIBI_BLINK_CONFIG.durationS) {
        this.blinkActive = false;
        this.blinkTimer = 0;
        if (this.pendingSecondBlink) {
          this.pendingSecondBlink = false;
          this.doubleBlinkDelay = CHIBI_BLINK_CONFIG.doubleBlinkGapS;
        } else {
          this.blinkCountdown = this.nextBlinkDelay();
        }
      }
      return;
    }

    if (this.doubleBlinkDelay > 0) {
      this.doubleBlinkDelay -= dt;
      if (this.doubleBlinkDelay <= 0) {
        this.doubleBlinkDelay = 0;
        this.blinkActive = true;
        this.blinkTimer = 0;
      }
      return;
    }

    this.blinkCountdown -= dt;
    if (this.blinkCountdown <= 0) {
      this.blinkActive = true;
      this.blinkTimer = 0;
      this.pendingSecondBlink = this.rng() < CHIBI_BLINK_CONFIG.doubleBlinkChance;
    }
  }

  private currentBlinkAmount(): number {
    if (!this.blinkActive) return 0;
    const p = clampNumber(this.blinkTimer / CHIBI_BLINK_CONFIG.durationS, 0, 1, 0);
    return p < 0.45 ? smoothstep(0, 0.45, p) : 1 - smoothstep(0.45, 1, p);
  }

  private advanceGlance(dt: number): void {
    if (this.glanceHoldRemaining > 0) {
      this.glanceHoldRemaining -= dt;
      if (this.glanceHoldRemaining <= 0) {
        this.glanceHoldRemaining = 0;
        this.gazeTargetX = 0;
        this.gazeTargetY = 0;
        this.glanceCountdown = this.nextGlanceDelay();
      }
    } else {
      this.glanceCountdown -= dt;
      if (this.glanceCountdown <= 0) {
        this.glanceHoldRemaining = this.nextGlanceHold();
        const target = this.pickGlanceTarget();
        this.gazeTargetX = target.x;
        this.gazeTargetY = target.y;
      }
    }

    const damp = this.mood === 'Sleepy' ? 0.25 : 1;
    const alpha = 1 - Math.exp(-dt * CHIBI_GLANCE_CONFIG.gazeSmoothingRate);
    this.gazeX += (this.gazeTargetX * damp - this.gazeX) * alpha;
    this.gazeY += (this.gazeTargetY * damp - this.gazeY) * alpha;
  }

  private pickGlanceTarget(): { x: number; y: number } {
    const rx = this.rng() * 2 - 1;
    const ry = this.rng() * 2 - 1;
    switch (this.mood) {
      case 'Thinking':
        return {
          x: 0.2 + this.rng() * 0.45,
          y: -0.5 + this.rng() * 0.35,
        };
      case 'Curious':
        return {
          x: (rx >= 0 ? 1 : -1) * (0.28 + Math.abs(rx) * 0.48),
          y: ry * 0.24,
        };
      case 'Sad':
        return {
          x: rx * 0.42,
          y: 0.15 + this.rng() * 0.35,
        };
      case 'Sleepy':
        return {
          x: rx * 0.2,
          y: 0.15 + this.rng() * 0.2,
        };
      default:
        return {
          x: rx * 0.62,
          y: ry * 0.3,
        };
    }
  }

  private nextBlinkDelay(): number {
    const span = CHIBI_BLINK_CONFIG.maxIntervalS - CHIBI_BLINK_CONFIG.minIntervalS;
    return CHIBI_BLINK_CONFIG.minIntervalS + this.rng() * span;
  }

  private nextGlanceDelay(): number {
    const span = CHIBI_GLANCE_CONFIG.maxIntervalS - CHIBI_GLANCE_CONFIG.minIntervalS;
    return CHIBI_GLANCE_CONFIG.minIntervalS + this.rng() * span;
  }

  private nextGlanceHold(): number {
    const span = CHIBI_GLANCE_CONFIG.maxHoldS - CHIBI_GLANCE_CONFIG.minHoldS;
    return CHIBI_GLANCE_CONFIG.minHoldS + this.rng() * span;
  }

  private evaluatePose(_dt: number, _audioLevel: number | null, blinkPulse: number): ChibiPose {
    const t = this.moodElapsed;
    const period = CHIBI_MOOD_PERIODS[this.mood];
    const s = smoothstep01(triangleWave01(t, period));
    const sway = smoothstep01(triangleWave01(t, period * 2)) * 2 - 1;

    let floatY = 0;
    let tiltDeg = 0;
    let stretchY = 1;
    let squashX = 1;
    let moodBlink = 0;
    let glow = 0.1;

    switch (this.mood) {
      case 'Idle':
        floatY = -1.7 * s;
        tiltDeg = 0.85 * sway;
        stretchY = 1 + 0.014 * s;
        squashX = 1 - 0.008 * s;
        glow = 0.12 + 0.08 * s;
        break;
      case 'Attentive':
        floatY = -1.1 - 1.6 * s;
        tiltDeg = -1.2 + 0.7 * sway;
        stretchY = 1.01 + 0.015 * s;
        squashX = 0.994 - 0.009 * s;
        glow = 0.28 + 0.16 * s;
        break;
      case 'Thinking':
        floatY = -0.8 - 1.5 * s;
        tiltDeg = 2.6 + 1.5 * sway;
        stretchY = 1.006 + 0.01 * s;
        squashX = 0.996 - 0.006 * s;
        glow = 0.34 + 0.16 * s;
        break;
      case 'Working':
        floatY = 0.4 - 1.9 * s;
        tiltDeg = -2.0 + 1.1 * sway;
        stretchY = 0.985 + 0.02 * s;
        squashX = 1.012 - 0.014 * s;
        glow = 0.48 + 0.22 * s;
        break;
      case 'Curious':
        floatY = -0.7 - 1.5 * s;
        tiltDeg = 3.8 + 1.3 * sway;
        stretchY = 1.008 + 0.012 * s;
        squashX = 0.995 - 0.008 * s;
        glow = 0.4 + 0.18 * s;
        break;
      case 'Happy': {
        const audio = this.followAudioLevel ? this.smoothedAudio : 0;
        floatY = -0.8 - 1.2 * s - 2.6 * audio;
        tiltDeg = 1.1 * sway + 0.9 * Math.sin(t * 4.2) * audio;
        stretchY = 1.006 + 0.01 * s + 0.03 * audio;
        squashX = 0.996 - 0.006 * s - 0.018 * audio;
        glow = 0.34 + 0.14 * s + 0.4 * audio;
        break;
      }
      case 'Celebrating':
        floatY = -2.0 - 2.4 * s;
        tiltDeg = 2.6 * sway;
        stretchY = 1.016 + 0.024 * s;
        squashX = 0.989 - 0.015 * s;
        glow = 0.65 + 0.25 * s;
        break;
      case 'Sad':
        floatY = 1.2 + 1.4 * s;
        tiltDeg = -3.4 - 0.9 * s;
        stretchY = 0.976 - 0.014 * s;
        squashX = 1.018 + 0.01 * s;
        moodBlink = 0.22 + 0.08 * s;
        glow = 0.06 + 0.04 * (1 - s);
        break;
      case 'Sleepy':
        floatY = 1.6 + 1.6 * s;
        tiltDeg = 1.8 + 1.2 * sway;
        stretchY = 0.968 - 0.014 * s;
        squashX = 1.022 + 0.012 * s;
        moodBlink = 0.74 + 0.12 * s;
        glow = 0.03 + 0.03 * s;
        break;
    }

    const gDelta = this.evaluateGestureDelta();
    floatY += gDelta.floatY;
    tiltDeg += gDelta.tiltDeg;
    stretchY += gDelta.stretchY;
    squashX += gDelta.squashX;
    glow += gDelta.glow;

    const blink = Math.max(blinkPulse, moodBlink + gDelta.blink);
    const effectPeriod = EFFECT_PERIODS[this.effect];
    const effectPhase = this.effect === 'none' ? 0 : (t % effectPeriod) / effectPeriod;

    return clampPose({
      floatY,
      tiltDeg,
      stretchY,
      squashX,
      blink,
      gazeX: this.gazeX,
      gazeY: this.gazeY,
      glow,
      effect: this.effect,
      effectPhase,
    });
  }

  private evaluateGestureDelta(): GestureDelta {
    const g = this.activeGesture;
    if (g === 'none') {
      return { floatY: 0, tiltDeg: 0, stretchY: 0, squashX: 0, blink: 0, glow: 0 };
    }
    const duration = CHIBI_GESTURE_DURATIONS[g];
    if (duration <= 0) {
      return { floatY: 0, tiltDeg: 0, stretchY: 0, squashX: 0, blink: 0, glow: 0 };
    }
    const p = clampNumber(this.gestureElapsed / duration, 0, 1, 0);
    const env = smoothstep(0, 0.16, p) * (1 - smoothstep(0.78, 1, p));

    switch (g) {
      case 'Wave':
        return {
          floatY: -2.2 * env,
          tiltDeg: 5.0 * Math.sin(p * Math.PI * 3) * env,
          stretchY: 0.02 * env,
          squashX: -0.012 * env,
          blink: 0,
          glow: 0.18 * env,
        };
      case 'Hop': {
        if (p < 0.65) {
          const arc = Math.sin((p / 0.65) * Math.PI);
          return {
            floatY: -5.0 * arc,
            tiltDeg: -1.8 * arc,
            stretchY: 0.04 * arc,
            squashX: -0.025 * arc,
            blink: 0,
            glow: 0.22 * arc,
          };
        }
        const settle = Math.sin(((p - 0.65) / 0.35) * Math.PI);
        return {
          floatY: 1.4 * settle,
          tiltDeg: 0,
          stretchY: -0.024 * settle,
          squashX: 0.024 * settle,
          blink: 0,
          glow: 0.08 * settle,
        };
      }
      case 'Celebrate': {
        const bounce = Math.abs(Math.sin(p * Math.PI * 2));
        return {
          floatY: -4.0 * bounce * env,
          tiltDeg: 4.8 * Math.sin(p * Math.PI * 4) * env,
          stretchY: 0.03 * bounce * env,
          squashX: -0.018 * bounce * env,
          blink: 0,
          glow: 0.25 * env,
        };
      }
      case 'Sigh': {
        if (p < 0.28) {
          const inhale = smoothstep(0, 0.28, p);
          return {
            floatY: -1.1 * inhale,
            tiltDeg: 0.6 * inhale,
            stretchY: 0.015 * inhale,
            squashX: -0.008 * inhale,
            blink: 0.18 * inhale,
            glow: 0,
          };
        }
        const exhale = smoothstep(0.28, 0.65, p) * (1 - smoothstep(0.75, 1, p));
        return {
          floatY: 2.6 * exhale,
          tiltDeg: -3.2 * exhale,
          stretchY: -0.026 * exhale,
          squashX: 0.022 * exhale,
          blink: 0.42 * exhale,
          glow: 0,
        };
      }
      case 'LightSigh': {
        const drop = smoothstep(0.15, 0.55, p) * (1 - smoothstep(0.65, 1, p));
        return {
          floatY: 1.5 * drop,
          tiltDeg: -2.0 * drop,
          stretchY: -0.015 * drop,
          squashX: 0.014 * drop,
          blink: 0.25 * drop,
          glow: 0,
        };
      }
      case 'Tilt':
        return {
          floatY: -1.0 * env,
          tiltDeg: 4.0 * env,
          stretchY: 0.012 * env,
          squashX: -0.006 * env,
          blink: 0,
          glow: 0.16 * env,
        };
      case 'Yawn': {
        const peak = Math.sin(p * Math.PI);
        return {
          floatY: 1.2 * peak,
          tiltDeg: 2.2 * peak,
          stretchY: p < 0.45 ? 0.018 * smoothstep(0, 0.45, p) : -0.022 * smoothstep(0.45, 0.9, p),
          squashX: 0.014 * peak,
          blink: 0.34 * peak,
          glow: 0,
        };
      }
    }
  }
}
