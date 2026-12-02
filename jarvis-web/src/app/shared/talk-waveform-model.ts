export type TalkWaveformMode = 'idle' | 'thinking' | 'listening' | 'speaking';

export const ALL_TALK_WAVEFORM_MODES: readonly TalkWaveformMode[] = [
  'idle',
  'thinking',
  'listening',
  'speaking',
];

export const TALK_WAVEFORM_MAX_FPS = 30;
export const TALK_WAVEFORM_MAX_DT_S = 0.1;
export const TALK_WAVEFORM_ATTACK_RATE = 18;
export const TALK_WAVEFORM_RELEASE_RATE = 6;
export const TALK_WAVEFORM_DEFAULT_BARS = 20;

export function clampWaveform01(value: number, fallback = 0): number {
  if (!Number.isFinite(value)) {
    return Math.min(1, Math.max(0, fallback));
  }
  if (value < 0) return 0;
  if (value > 1) return 1;
  return value;
}

/** Computes instantaneous target energy in [0, 1] for TalkWaveform. */
export function targetWaveformAmplitude(
  mode: TalkWaveformMode,
  audioLevel: number | null | undefined,
  timeSeconds: number,
  hasSpeech = false,
): number {
  const t = Number.isFinite(timeSeconds) ? timeSeconds : 0;
  const hasLevel =
    audioLevel !== null && audioLevel !== undefined && Number.isFinite(audioLevel);
  const level = hasLevel ? clampWaveform01(audioLevel, 0) : 0;

  switch (mode) {
    case 'idle':
      return 0.05;
    case 'thinking':
      return clampWaveform01(0.16 + 0.1 * (0.5 + 0.5 * Math.sin(1.6 * t)), 0.16);
    case 'listening':
      return clampWaveform01(
        hasSpeech ? 0.55 + 0.45 * level : 0.3 + 0.65 * level,
        0.3,
      );
    case 'speaking':
      if (hasLevel) {
        return clampWaveform01(0.25 + 0.75 * level, 0.25);
      }
      return clampWaveform01(0.7 * (0.55 + 0.45 * Math.abs(Math.sin(5 * t))), 0.385);
  }
}

/** NEXA-side exponential attack/release smoother over normalized waveform energy. */
export function smoothWaveformLevel(
  current: number,
  target: number,
  dtSeconds: number,
  attackRate = TALK_WAVEFORM_ATTACK_RATE,
  releaseRate = TALK_WAVEFORM_RELEASE_RATE,
): number {
  const cur = clampWaveform01(current, 0);
  const tgt = clampWaveform01(target, 0);
  const dt =
    Number.isFinite(dtSeconds) && dtSeconds > 0
      ? Math.min(dtSeconds, TALK_WAVEFORM_MAX_DT_S)
      : 0;
  if (dt === 0) {
    return cur;
  }
  const rawRate = tgt >= cur ? attackRate : releaseRate;
  const rate = Number.isFinite(rawRate) && rawRate > 0 ? rawRate : TALK_WAVEFORM_RELEASE_RATE;
  const alpha = 1 - Math.exp(-dt * rate);
  return clampWaveform01(cur + (tgt - cur) * alpha, cur);
}

/** Computes normalized bar heights in [0.12, 1.0] for rendering the waveform strip. */
export function computeWaveformBars(
  energy: number,
  timeSeconds: number,
  barCount = TALK_WAVEFORM_DEFAULT_BARS,
  frozen = false,
): number[] {
  const count = Number.isFinite(barCount)
    ? Math.max(1, Math.min(64, Math.round(barCount)))
    : TALK_WAVEFORM_DEFAULT_BARS;
  const e = clampWaveform01(energy, 0);
  const t = frozen || !Number.isFinite(timeSeconds) ? 0 : timeSeconds;

  const bars: number[] = [];
  for (let i = 0; i < count; i += 1) {
    const pos = count === 1 ? 0.5 : i / (count - 1);
    const bell = 0.45 + 0.55 * Math.sin(pos * Math.PI);
    if (frozen) {
      bars.push(Math.max(0.12, Math.min(1, 0.12 + e * 0.72 * bell)));
    } else {
      const mod =
        0.62 +
        0.24 * Math.sin(t * 7.2 + i * 0.72) +
        0.14 * Math.cos(t * 4.3 - i * 1.15);
      bars.push(Math.max(0.12, Math.min(1, 0.12 + e * 0.88 * bell * mod)));
    }
  }
  return bars;
}

export function shouldFreezeWaveform(
  mode: TalkWaveformMode,
  reduced: boolean,
  paused: boolean,
  docHidden: boolean,
): boolean {
  return mode === 'idle' || reduced || paused || docHidden;
}
