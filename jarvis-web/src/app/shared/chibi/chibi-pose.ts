export type ChibiAvatarState =
  | 'hidden'
  | 'offline'
  | 'awakening'
  | 'idle'
  | 'listening'
  | 'thinking'
  | 'executing'
  | 'waiting_approval'
  | 'cloud_consent'
  | 'speaking'
  | 'completion'
  | 'partial'
  | 'error'
  | 'cancelled';

export const ALL_CHIBI_AVATAR_STATES: readonly ChibiAvatarState[] = [
  'hidden',
  'offline',
  'awakening',
  'idle',
  'listening',
  'thinking',
  'executing',
  'waiting_approval',
  'cloud_consent',
  'speaking',
  'completion',
  'partial',
  'error',
  'cancelled',
];

export type ChibiMood =
  | 'Idle'
  | 'Curious'
  | 'Thinking'
  | 'Working'
  | 'Happy'
  | 'Celebrating'
  | 'Sad'
  | 'Sleepy'
  | 'Attentive';

export const ALL_CHIBI_MOODS: readonly ChibiMood[] = [
  'Idle',
  'Curious',
  'Thinking',
  'Working',
  'Happy',
  'Celebrating',
  'Sad',
  'Sleepy',
  'Attentive',
];

export type ChibiGesture =
  | 'none'
  | 'Wave'
  | 'Hop'
  | 'Celebrate'
  | 'Sigh'
  | 'Tilt'
  | 'LightSigh'
  | 'Yawn';

export const CHIBI_GESTURE_DURATIONS: Readonly<Record<ChibiGesture, number>> = {
  none: 0,
  Wave: 1.5,
  Hop: 0.7,
  Celebrate: 2.4,
  Sigh: 1.8,
  Tilt: 1.1,
  LightSigh: 1.2,
  Yawn: 1.6,
};

export type ChibiEffect = 'none' | 'sparkles' | 'zzz' | 'dots' | 'sparks' | 'sweat' | 'alert';

export const ALL_CHIBI_EFFECTS: readonly ChibiEffect[] = [
  'none',
  'sparkles',
  'zzz',
  'dots',
  'sparks',
  'sweat',
  'alert',
];

export interface ChibiPose {
  readonly floatY: number;
  readonly tiltDeg: number;
  readonly stretchY: number;
  readonly squashX: number;
  readonly blink: number;
  readonly gazeX: number;
  readonly gazeY: number;
  readonly glow: number;
  readonly effect: ChibiEffect;
  readonly effectPhase: number;
}

export interface ChibiNumericRange {
  readonly min: number;
  readonly max: number;
}

export const CHIBI_POSE_BOUNDS: {
  readonly floatY: ChibiNumericRange;
  readonly tiltDeg: ChibiNumericRange;
  readonly stretchY: ChibiNumericRange;
  readonly squashX: ChibiNumericRange;
  readonly blink: ChibiNumericRange;
  readonly gazeX: ChibiNumericRange;
  readonly gazeY: ChibiNumericRange;
  readonly glow: ChibiNumericRange;
  readonly effectPhase: ChibiNumericRange;
} = {
  floatY: { min: -8, max: 6 },
  tiltDeg: { min: -10, max: 10 },
  stretchY: { min: 0.92, max: 1.08 },
  squashX: { min: 0.92, max: 1.08 },
  blink: { min: 0, max: 1 },
  gazeX: { min: -1, max: 1 },
  gazeY: { min: -1, max: 1 },
  glow: { min: 0, max: 1 },
  effectPhase: { min: 0, max: 1 },
};

export const NEUTRAL_POSE: ChibiPose = {
  floatY: 0,
  tiltDeg: 0,
  stretchY: 1,
  squashX: 1,
  blink: 0,
  gazeX: 0,
  gazeY: 0,
  glow: 0,
  effect: 'none',
  effectPhase: 0,
};

export interface ChibiEyeBox {
  readonly x: number;
  readonly y: number;
  readonly width: number;
  readonly height: number;
  readonly cx: number;
  readonly cy: number;
}

export interface ChibiEyeRig {
  readonly eyelidSkinHex: string;
  readonly eyelidShadowHex: string;
  readonly lashHex: string;
  readonly maxGazeShiftNorm: { readonly x: number; readonly y: number };
  readonly left: ChibiEyeBox;
  readonly right: ChibiEyeBox;
}

/** Normalized coordinates measured from `nexa-chibi-transparent.png` (1024x1024 RGBA). */
export const CHIBI_DEFAULT_EYE_RIG: ChibiEyeRig = {
  eyelidSkinHex: '#fee9d3',
  eyelidShadowHex: '#f3cbb6',
  lashHex: '#3a1816',
  maxGazeShiftNorm: { x: 0.011, y: 0.008 },
  left: { x: 0.3965, y: 0.3311, width: 0.082, height: 0.0703, cx: 0.4375, cy: 0.3662 },
  right: { x: 0.5566, y: 0.334, width: 0.0781, height: 0.0674, cx: 0.5957, cy: 0.3677 },
};

export function clampNumber(value: number, min: number, max: number, fallback = 0): number {
  if (!Number.isFinite(value)) {
    return Math.min(max, Math.max(min, fallback));
  }
  if (value < min) return min;
  if (value > max) return max;
  return value;
}

export function clampPose(pose: ChibiPose): ChibiPose {
  const validEffect = ALL_CHIBI_EFFECTS.includes(pose.effect) ? pose.effect : 'none';
  return {
    floatY: clampNumber(pose.floatY, CHIBI_POSE_BOUNDS.floatY.min, CHIBI_POSE_BOUNDS.floatY.max, 0),
    tiltDeg: clampNumber(pose.tiltDeg, CHIBI_POSE_BOUNDS.tiltDeg.min, CHIBI_POSE_BOUNDS.tiltDeg.max, 0),
    stretchY: clampNumber(pose.stretchY, CHIBI_POSE_BOUNDS.stretchY.min, CHIBI_POSE_BOUNDS.stretchY.max, 1),
    squashX: clampNumber(pose.squashX, CHIBI_POSE_BOUNDS.squashX.min, CHIBI_POSE_BOUNDS.squashX.max, 1),
    blink: clampNumber(pose.blink, CHIBI_POSE_BOUNDS.blink.min, CHIBI_POSE_BOUNDS.blink.max, 0),
    gazeX: clampNumber(pose.gazeX, CHIBI_POSE_BOUNDS.gazeX.min, CHIBI_POSE_BOUNDS.gazeX.max, 0),
    gazeY: clampNumber(pose.gazeY, CHIBI_POSE_BOUNDS.gazeY.min, CHIBI_POSE_BOUNDS.gazeY.max, 0),
    glow: clampNumber(pose.glow, CHIBI_POSE_BOUNDS.glow.min, CHIBI_POSE_BOUNDS.glow.max, 0),
    effect: validEffect,
    effectPhase: clampNumber(
      pose.effectPhase,
      CHIBI_POSE_BOUNDS.effectPhase.min,
      CHIBI_POSE_BOUNDS.effectPhase.max,
      0,
    ),
  };
}

export function smoothstep01(t: number): number {
  const u = clampNumber(t, 0, 1, 0);
  return u * u * (3 - 2 * u);
}

export function smoothstep(edge0: number, edge1: number, x: number): number {
  if (!Number.isFinite(edge0) || !Number.isFinite(edge1) || !Number.isFinite(x)) {
    return 0;
  }
  if (edge1 === edge0) {
    return x >= edge1 ? 1 : 0;
  }
  if (edge1 < edge0) {
    return smoothstep(edge1, edge0, x);
  }
  return smoothstep01((x - edge0) / (edge1 - edge0));
}

const STATIC_MOOD_POSES: Readonly<Record<ChibiMood, ChibiPose>> = {
  Idle: {
    floatY: -0.6,
    tiltDeg: 0,
    stretchY: 1.005,
    squashX: 0.996,
    blink: 0,
    gazeX: 0,
    gazeY: 0,
    glow: 0.14,
    effect: 'none',
    effectPhase: 0,
  },
  Attentive: {
    floatY: -1.8,
    tiltDeg: -1.6,
    stretchY: 1.018,
    squashX: 0.988,
    blink: 0,
    gazeX: 0.18,
    gazeY: -0.06,
    glow: 0.34,
    effect: 'none',
    effectPhase: 0,
  },
  Thinking: {
    floatY: -1.4,
    tiltDeg: 3.4,
    stretchY: 1.01,
    squashX: 0.992,
    blink: 0.08,
    gazeX: 0.42,
    gazeY: -0.35,
    glow: 0.42,
    effect: 'dots',
    effectPhase: 0.55,
  },
  Working: {
    floatY: 0.8,
    tiltDeg: -2.6,
    stretchY: 0.982,
    squashX: 1.018,
    blink: 0,
    gazeX: -0.14,
    gazeY: 0.18,
    glow: 0.58,
    effect: 'sparks',
    effectPhase: 0.45,
  },
  Curious: {
    floatY: -1.2,
    tiltDeg: 4.8,
    stretchY: 1.014,
    squashX: 0.99,
    blink: 0,
    gazeX: 0.48,
    gazeY: -0.1,
    glow: 0.48,
    effect: 'alert',
    effectPhase: 0.65,
  },
  Happy: {
    floatY: -2.4,
    tiltDeg: -1.2,
    stretchY: 1.024,
    squashX: 0.982,
    blink: 0.12,
    gazeX: 0,
    gazeY: -0.08,
    glow: 0.54,
    effect: 'none',
    effectPhase: 0,
  },
  Celebrating: {
    floatY: -4.2,
    tiltDeg: -3.2,
    stretchY: 1.045,
    squashX: 0.968,
    blink: 0.2,
    gazeX: 0,
    gazeY: -0.18,
    glow: 0.82,
    effect: 'sparkles',
    effectPhase: 0.6,
  },
  Sad: {
    floatY: 2.2,
    tiltDeg: -4.2,
    stretchY: 0.962,
    squashX: 1.028,
    blink: 0.38,
    gazeX: -0.22,
    gazeY: 0.42,
    glow: 0.08,
    effect: 'none',
    effectPhase: 0,
  },
  Sleepy: {
    floatY: 2.8,
    tiltDeg: 2.4,
    stretchY: 0.955,
    squashX: 1.032,
    blink: 0.84,
    gazeX: 0,
    gazeY: 0.28,
    glow: 0.04,
    effect: 'zzz',
    effectPhase: 0.5,
  },
};

/** Returns a distinct, clamped static pose per mood for reduced-motion mode. */
export function staticPose(mood: ChibiMood, effectOverride?: ChibiEffect): ChibiPose {
  const base = STATIC_MOOD_POSES[mood] ?? NEUTRAL_POSE;
  if (effectOverride === undefined) {
    return clampPose(base);
  }
  const phase = effectOverride === 'none' ? 0 : base.effectPhase || 0.5;
  return clampPose({
    floatY: base.floatY,
    tiltDeg: base.tiltDeg,
    stretchY: base.stretchY,
    squashX: base.squashX,
    blink: base.blink,
    gazeX: base.gazeX,
    gazeY: base.gazeY,
    glow: base.glow,
    effect: effectOverride,
    effectPhase: phase,
  });
}

export interface ChibiStateBehavior {
  readonly mood: ChibiMood | null;
  readonly entryGesture: ChibiGesture;
  readonly effect: ChibiEffect;
  readonly paused: boolean;
  readonly followAudioLevel: boolean;
}

export function mapStateToChibiBehavior(
  state: ChibiAvatarState,
  isFirstIdle = false,
): ChibiStateBehavior {
  switch (state) {
    case 'idle':
      return {
        mood: 'Idle',
        entryGesture: isFirstIdle ? 'Wave' : 'none',
        effect: 'none',
        paused: false,
        followAudioLevel: false,
      };
    case 'awakening':
      return {
        mood: 'Attentive',
        entryGesture: 'Hop',
        effect: 'none',
        paused: false,
        followAudioLevel: false,
      };
    case 'listening':
      return {
        mood: 'Attentive',
        entryGesture: 'none',
        effect: 'none',
        paused: false,
        followAudioLevel: false,
      };
    case 'thinking':
      return {
        mood: 'Thinking',
        entryGesture: 'none',
        effect: 'dots',
        paused: false,
        followAudioLevel: false,
      };
    case 'executing':
      return {
        mood: 'Working',
        entryGesture: 'none',
        effect: 'sparks',
        paused: false,
        followAudioLevel: false,
      };
    case 'waiting_approval':
    case 'cloud_consent':
      return {
        mood: 'Curious',
        entryGesture: 'Tilt',
        effect: 'alert',
        paused: false,
        followAudioLevel: false,
      };
    case 'speaking':
      return {
        mood: 'Happy',
        entryGesture: 'none',
        effect: 'none',
        paused: false,
        followAudioLevel: true,
      };
    case 'completion':
      return {
        mood: 'Celebrating',
        entryGesture: 'Celebrate',
        effect: 'sparkles',
        paused: false,
        followAudioLevel: false,
      };
    case 'partial':
      return {
        mood: 'Curious',
        entryGesture: 'LightSigh',
        effect: 'sweat',
        paused: false,
        followAudioLevel: false,
      };
    case 'error':
      return {
        mood: 'Sad',
        entryGesture: 'Sigh',
        effect: 'none',
        paused: false,
        followAudioLevel: false,
      };
    case 'cancelled':
      return {
        mood: 'Idle',
        entryGesture: 'none',
        effect: 'none',
        paused: false,
        followAudioLevel: false,
      };
    case 'offline':
      return {
        mood: 'Sleepy',
        entryGesture: 'Yawn',
        effect: 'zzz',
        paused: false,
        followAudioLevel: false,
      };
    case 'hidden':
    default:
      return {
        mood: null,
        entryGesture: 'none',
        effect: 'none',
        paused: true,
        followAudioLevel: false,
      };
  }
}
