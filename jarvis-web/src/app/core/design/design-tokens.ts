export type ThemeVariant = 'ethereal' | 'humanized' | 'monochrome';
export type ColorMode = 'dark' | 'light';

export interface TokenPalette {
  readonly bg: string;
  readonly bgRaised: string;
  readonly bgSubtle: string;
  readonly bgHover: string;
  readonly inputBg: string;
  readonly text: string;
  readonly textStrong: string;
  readonly muted: string;
  readonly border: string;
  readonly borderSubtle: string;
  readonly accent: string;
  readonly accentSubtle: string;
  readonly onAccent: string;
  readonly ok: string;
  readonly okSubtle: string;
  readonly warn: string;
  readonly warnSubtle: string;
  readonly danger: string;
  readonly dangerSubtle: string;
  readonly info: string;
  readonly infoSubtle: string;
}

export const NEXA_SCALES = {
  space: {
    1: '4px',
    2: '8px',
    3: '12px',
    4: '16px',
    5: '20px',
    6: '24px',
    7: '28px',
    8: '32px',
  },
  radius: {
    sm: '6px',
    md: '10px',
    lg: '14px',
    xl: '20px',
  },
  text: {
    xs: '11px',
    sm: '12px',
    md: '14px',
    lg: '16px',
  },
  duration: {
    1: '75ms',
    2: '100ms',
    3: '180ms',
    4: '300ms',
  },
  focus: '2px solid var(--nx-accent)',
} as const;

const DARK_SEMANTIC = {
  ok: '#4ade80',
  okSubtle: 'rgba(74, 222, 128, 0.14)',
  warn: '#fbbf24',
  warnSubtle: 'rgba(251, 191, 36, 0.14)',
  danger: '#fca5a5',
  dangerSubtle: 'rgba(248, 113, 113, 0.15)',
  info: '#7dd3fc',
  infoSubtle: 'rgba(125, 211, 252, 0.14)',
} as const;

const LIGHT_SEMANTIC = {
  ok: '#12673f',
  okSubtle: 'rgba(18, 103, 63, 0.10)',
  warn: '#8a5200',
  warnSubtle: 'rgba(180, 110, 0, 0.11)',
  danger: '#b42318',
  dangerSubtle: 'rgba(180, 35, 24, 0.10)',
  info: '#0369a1',
  infoSubtle: 'rgba(3, 105, 161, 0.10)',
} as const;

export const NEXA_TOKEN_PALETTES: Record<ColorMode, Record<ThemeVariant, TokenPalette>> = {
  dark: {
    ethereal: {
      bg: '#080a12',
      bgRaised: '#141928',
      bgSubtle: '#1d2233',
      bgHover: '#282f45',
      inputBg: '#0f1320',
      text: '#e9edfb',
      textStrong: '#fafbff',
      muted: '#b3bdd5',
      border: 'rgba(226, 224, 240, 0.14)',
      borderSubtle: 'rgba(226, 224, 240, 0.08)',
      accent: '#b4c6ff',
      accentSubtle: 'rgba(180, 198, 255, 0.14)',
      onAccent: '#080a12',
      ...DARK_SEMANTIC,
    },
    humanized: {
      bg: '#0e0c0b',
      bgRaised: '#171412',
      bgSubtle: '#1f1b18',
      bgHover: '#29231f',
      inputBg: '#120f0d',
      text: '#efe9e2',
      textStrong: '#faf6f1',
      muted: '#b3a496',
      border: 'rgba(239, 233, 226, 0.14)',
      borderSubtle: 'rgba(239, 233, 226, 0.08)',
      accent: '#e5c696',
      accentSubtle: 'rgba(229, 198, 150, 0.14)',
      onAccent: '#120f0d',
      ...DARK_SEMANTIC,
    },
    monochrome: {
      bg: '#09090b',
      bgRaised: '#141418',
      bgSubtle: '#1c1c22',
      bgHover: '#25252d',
      inputBg: '#0d0d10',
      text: '#ececf0',
      textStrong: '#ffffff',
      muted: '#a1a1aa',
      border: 'rgba(244, 244, 245, 0.14)',
      borderSubtle: 'rgba(244, 244, 245, 0.08)',
      accent: '#e4e4e7',
      accentSubtle: 'rgba(228, 228, 231, 0.13)',
      onAccent: '#09090b',
      ...DARK_SEMANTIC,
    },
  },
  light: {
    ethereal: {
      bg: '#f5f6fa',
      bgRaised: '#ffffff',
      bgSubtle: '#eceff6',
      bgHover: '#e3e7f2',
      inputBg: '#ffffff',
      text: '#1a1d29',
      textStrong: '#0c0e16',
      muted: '#52586b',
      border: 'rgba(15, 23, 42, 0.14)',
      borderSubtle: 'rgba(15, 23, 42, 0.08)',
      accent: '#553ec2',
      accentSubtle: 'rgba(85, 62, 194, 0.10)',
      onAccent: '#ffffff',
      ...LIGHT_SEMANTIC,
    },
    humanized: {
      bg: '#f8f5f0',
      bgRaised: '#ffffff',
      bgSubtle: '#efeae2',
      bgHover: '#e6dfd4',
      inputBg: '#ffffff',
      text: '#27211c',
      textStrong: '#14100d',
      muted: '#61554a',
      border: 'rgba(39, 33, 28, 0.15)',
      borderSubtle: 'rgba(39, 33, 28, 0.08)',
      accent: '#82531c',
      accentSubtle: 'rgba(130, 83, 28, 0.10)',
      onAccent: '#ffffff',
      ...LIGHT_SEMANTIC,
    },
    monochrome: {
      bg: '#f4f4f6',
      bgRaised: '#ffffff',
      bgSubtle: '#eaeaef',
      bgHover: '#e0e0e7',
      inputBg: '#ffffff',
      text: '#18181b',
      textStrong: '#09090b',
      muted: '#52525b',
      border: 'rgba(24, 24, 27, 0.15)',
      borderSubtle: 'rgba(24, 24, 27, 0.08)',
      accent: '#27272a',
      accentSubtle: 'rgba(39, 39, 42, 0.09)',
      onAccent: '#ffffff',
      ...LIGHT_SEMANTIC,
    },
  },
};

export interface RgbaColor {
  readonly r: number;
  readonly g: number;
  readonly b: number;
  readonly a: number;
}

export interface ContrastCheckRow {
  readonly mode: ColorMode;
  readonly theme: ThemeVariant;
  readonly pair: string;
  readonly foreground: string;
  readonly background: string;
  readonly ratio: number;
  readonly minRequired: number;
  readonly pass: boolean;
}

export function parseColor(cssColor: string): RgbaColor {
  const trimmed = cssColor.trim();
  if (trimmed.startsWith('#')) {
    const hex = trimmed.slice(1);
    if (hex.length === 3) {
      return {
        r: parseInt(hex[0] + hex[0], 16),
        g: parseInt(hex[1] + hex[1], 16),
        b: parseInt(hex[2] + hex[2], 16),
        a: 1,
      };
    }
    if (hex.length === 6) {
      return {
        r: parseInt(hex.slice(0, 2), 16),
        g: parseInt(hex.slice(2, 4), 16),
        b: parseInt(hex.slice(4, 6), 16),
        a: 1,
      };
    }
  }

  const rgbaMatch = trimmed.match(/^rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)(?:\s*,\s*([\d.]+))?\s*\)$/i);
  if (rgbaMatch) {
    return {
      r: Number(rgbaMatch[1]),
      g: Number(rgbaMatch[2]),
      b: Number(rgbaMatch[3]),
      a: rgbaMatch[4] !== undefined ? Number(rgbaMatch[4]) : 1,
    };
  }

  throw new Error(`Unsupported color format: ${cssColor}`);
}

export function compositeOver(fg: RgbaColor, bg: RgbaColor): RgbaColor {
  const alpha = Math.max(0, Math.min(1, fg.a));
  return {
    r: fg.r * alpha + bg.r * (1 - alpha),
    g: fg.g * alpha + bg.g * (1 - alpha),
    b: fg.b * alpha + bg.b * (1 - alpha),
    a: 1,
  };
}

function linearizeChannel(channel: number): number {
  const srgb = Math.max(0, Math.min(255, channel)) / 255;
  return srgb <= 0.04045 ? srgb / 12.92 : Math.pow((srgb + 0.055) / 1.055, 2.4);
}

export function relativeLuminance(color: RgbaColor): number {
  const r = linearizeChannel(color.r);
  const g = linearizeChannel(color.g);
  const b = linearizeChannel(color.b);
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function contrastRatio(foregroundCss: string, backgroundCss: string): number {
  const bgParsed = parseColor(backgroundCss);
  const fgParsed = parseColor(foregroundCss);
  const bgOpaque = bgParsed.a < 1 ? compositeOver(bgParsed, { r: 0, g: 0, b: 0, a: 1 }) : bgParsed;
  const fgResolved = fgParsed.a < 1 ? compositeOver(fgParsed, bgOpaque) : fgParsed;

  const l1 = relativeLuminance(fgResolved);
  const l2 = relativeLuminance(bgOpaque);
  const lighter = Math.max(l1, l2);
  const darker = Math.min(l1, l2);
  return Number(((lighter + 0.05) / (darker + 0.05)).toFixed(2));
}

function formatRgb(c: RgbaColor): string {
  const toHex = (n: number) => Math.round(Math.max(0, Math.min(255, n))).toString(16).padStart(2, '0');
  return `#${toHex(c.r)}${toHex(c.g)}${toHex(c.b)}`;
}

export function resolveEffectiveBackground(overlayCss: string, baseCss: string): string {
  const overlay = parseColor(overlayCss);
  const base = parseColor(baseCss);
  return overlay.a < 1 ? formatRgb(compositeOver(overlay, base)) : formatRgb(overlay);
}

export function evaluatePaletteContrast(mode: ColorMode, theme: ThemeVariant): ContrastCheckRow[] {
  const p = NEXA_TOKEN_PALETTES[mode][theme];
  const bgSubtleSurface = p.bgSubtle;
  const accentSubtleRaised = resolveEffectiveBackground(p.accentSubtle, p.bgRaised);
  const okSubtleRaised = resolveEffectiveBackground(p.okSubtle, p.bgRaised);
  const warnSubtleRaised = resolveEffectiveBackground(p.warnSubtle, p.bgRaised);
  const dangerSubtleRaised = resolveEffectiveBackground(p.dangerSubtle, p.bgRaised);
  const infoSubtleRaised = resolveEffectiveBackground(p.infoSubtle, p.bgRaised);

  const checks: { pair: string; fg: string; bg: string; minRequired: number }[] = [
    { pair: 'text / bg', fg: p.text, bg: p.bg, minRequired: 4.5 },
    { pair: 'text / bg-raised', fg: p.text, bg: p.bgRaised, minRequired: 4.5 },
    { pair: 'text-strong / bg', fg: p.textStrong, bg: p.bg, minRequired: 4.5 },
    { pair: 'text-strong / bg-raised', fg: p.textStrong, bg: p.bgRaised, minRequired: 4.5 },
    { pair: 'muted / bg', fg: p.muted, bg: p.bg, minRequired: 4.5 },
    { pair: 'muted / bg-raised', fg: p.muted, bg: p.bgRaised, minRequired: 4.5 },
    { pair: 'muted / bg-subtle', fg: p.muted, bg: bgSubtleSurface, minRequired: 4.5 },
    { pair: 'accent / bg', fg: p.accent, bg: p.bg, minRequired: 4.5 },
    { pair: 'accent / bg-raised', fg: p.accent, bg: p.bgRaised, minRequired: 4.5 },
    { pair: 'accent / accent-subtle@raised', fg: p.accent, bg: accentSubtleRaised, minRequired: 4.5 },
    { pair: 'on-accent / accent', fg: p.onAccent, bg: p.accent, minRequired: 4.5 },
    { pair: 'ok / bg-raised', fg: p.ok, bg: p.bgRaised, minRequired: 4.5 },
    { pair: 'ok / ok-subtle@raised', fg: p.ok, bg: okSubtleRaised, minRequired: 4.5 },
    { pair: 'warn / bg-raised', fg: p.warn, bg: p.bgRaised, minRequired: 4.5 },
    { pair: 'warn / warn-subtle@raised', fg: p.warn, bg: warnSubtleRaised, minRequired: 4.5 },
    { pair: 'danger / bg-raised', fg: p.danger, bg: p.bgRaised, minRequired: 4.5 },
    { pair: 'danger / danger-subtle@raised', fg: p.danger, bg: dangerSubtleRaised, minRequired: 4.5 },
    { pair: 'info / bg-raised', fg: p.info, bg: p.bgRaised, minRequired: 4.5 },
    { pair: 'info / info-subtle@raised', fg: p.info, bg: infoSubtleRaised, minRequired: 4.5 },
  ];

  return checks.map((c) => {
    const ratio = contrastRatio(c.fg, c.bg);
    return {
      mode,
      theme,
      pair: c.pair,
      foreground: c.fg,
      background: c.bg,
      ratio,
      minRequired: c.minRequired,
      pass: ratio >= c.minRequired,
    };
  });
}

export function evaluateAllPaletteContrasts(): ContrastCheckRow[] {
  const modes: ColorMode[] = ['dark', 'light'];
  const themes: ThemeVariant[] = ['ethereal', 'humanized', 'monochrome'];
  const rows: ContrastCheckRow[] = [];
  for (const mode of modes) {
    for (const theme of themes) {
      rows.push(...evaluatePaletteContrast(mode, theme));
    }
  }
  return rows;
}

// Shared by the canvas, the one-pixel rotating edge and the progress dot.
export const LIVING_ORB = {
  idle:      { c1: '#38bdf8', c2: '#818cf8', c3: '#c084fc', dot: '#34d399', speed: 0.75 },
  listening: { c1: '#06b6d4', c2: '#3b82f6', c3: '#a855f7', dot: '#38bdf8', speed: 1.95 },
  thinking:  { c1: '#8b5cf6', c2: '#ec4899', c3: '#38bdf8', dot: '#a78bfa', speed: 2.35 },
  executing: { c1: '#10b981', c2: '#06b6d4', c3: '#3b82f6', dot: '#34d399', speed: 2.85 },
  approval:  { c1: '#f59e0b', c2: '#fb923c', c3: '#fde047', dot: '#fbbf24', speed: 1.25 },
  done:      { c1: '#10b981', c2: '#34d399', c3: '#6ee7b7', dot: '#34d399', speed: 1.10 },
  error:     { c1: '#f43f5e', c2: '#ef4444', c3: '#fb923c', dot: '#fb7185', speed: 1.50 },
} as const;
