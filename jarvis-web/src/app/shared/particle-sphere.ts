import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  input,
  signal,
  viewChild,
} from '@angular/core';

import { AiVisualState } from '../core/services/workspace-state';

export type ParticleSphereSize = 'sm' | 'md' | 'lg' | 'xl' | 'focus';
export type ParticleSphereQuality = 'auto' | 'high' | 'reduced';

interface Particle {
  readonly bx: number;
  readonly by: number;
  readonly bz: number;
  readonly shell: number;
  readonly phase: number;
  readonly size: number;
  readonly colorSlot: 0 | 1 | 2;
}

interface StateConfig {
  readonly rotY: number;
  readonly rotX: number;
  readonly turbulence: number;
  readonly ripple: number;
  readonly pulseAmp: number;
  readonly pulseFreq: number;
  readonly alpha: number;
  readonly haloAlpha: number;
  readonly palette: readonly [readonly [number, number, number], readonly [number, number, number], readonly [number, number, number]];
}

const STATE_CONFIGS: Record<AiVisualState, StateConfig> = {
  idle: {
    rotY: 0.24,
    rotX: 0.08,
    turbulence: 0.025,
    ripple: 0.0,
    pulseAmp: 0.022,
    pulseFreq: 1.4,
    alpha: 0.9,
    haloAlpha: 0.22,
    palette: [
      [56, 189, 248],
      [96, 165, 250],
      [139, 92, 246],
    ],
  },
  thinking: {
    rotY: 0.78,
    rotX: 0.28,
    turbulence: 0.085,
    ripple: 0.02,
    pulseAmp: 0.045,
    pulseFreq: 3.2,
    alpha: 0.96,
    haloAlpha: 0.3,
    palette: [
      [56, 189, 248],
      [129, 140, 248],
      [167, 139, 250],
    ],
  },
  executing: {
    rotY: 1.05,
    rotX: 0.35,
    turbulence: 0.06,
    ripple: 0.14,
    pulseAmp: 0.055,
    pulseFreq: 4.5,
    alpha: 1.0,
    haloAlpha: 0.34,
    palette: [
      [45, 212, 191],
      [56, 189, 248],
      [96, 165, 250],
    ],
  },
  speaking: {
    rotY: 0.52,
    rotX: 0.16,
    turbulence: 0.055,
    ripple: 0.05,
    pulseAmp: 0.105,
    pulseFreq: 7.4,
    alpha: 1.0,
    haloAlpha: 0.36,
    palette: [
      [56, 189, 248],
      [167, 139, 250],
      [103, 232, 249],
    ],
  },
  offline: {
    rotY: 0.05,
    rotX: 0.02,
    turbulence: 0.008,
    ripple: 0.0,
    pulseAmp: 0.008,
    pulseFreq: 0.7,
    alpha: 0.45,
    haloAlpha: 0.1,
    palette: [
      [245, 158, 11],
      [148, 163, 184],
      [100, 116, 139],
    ],
  },
  error: {
    rotY: 0.04,
    rotX: 0.015,
    turbulence: 0.012,
    ripple: 0.0,
    pulseAmp: 0.018,
    pulseFreq: 1.1,
    alpha: 0.58,
    haloAlpha: 0.14,
    palette: [
      [248, 113, 113],
      [251, 146, 60],
      [148, 163, 184],
    ],
  },
};

const SIZE_PX: Record<ParticleSphereSize, number> = {
  sm: 38,
  md: 92,
  lg: 212,
  xl: 260,
  focus: 344,
};

const PARTICLE_COUNTS: Record<ParticleSphereSize, number> = {
  sm: 72,
  md: 190,
  lg: 420,
  xl: 520,
  focus: 600,
};

const ARIA_LABELS: Record<AiVisualState, string> = {
  idle: 'Lõi hạt AI NEXA đang ở trạng thái sẵn sàng',
  thinking: 'Lõi hạt AI NEXA đang phân tích và suy nghĩ',
  executing: 'Lõi hạt AI NEXA đang thực thi công cụ trên Windows Agent',
  speaking: 'Lõi hạt AI NEXA đang phát phản hồi giọng nói',
  offline: 'Lõi hạt AI NEXA đang ở trạng thái ngoại tuyến',
  error: 'Lõi hạt AI NEXA đang báo hiệu trạng thái lỗi',
};

function createFibonacciParticles(count: number): Particle[] {
  const goldenAngle = Math.PI * (3 - Math.sqrt(5));
  const out: Particle[] = [];
  for (let i = 0; i < count; i++) {
    const t = (i + 0.5) / count;
    const y = 1 - 2 * t;
    const radiusAtY = Math.sqrt(Math.max(0, 1 - y * y));
    const theta = goldenAngle * i;
    const hash = Math.abs(Math.sin(i * 12.9898 + 78.233) * 43758.5453) % 1;
    const isInner = hash < 0.22;
    const shell = isInner ? 0.62 + (hash * 0.65) : 0.94 + ((hash * 10) % 1) * 0.08;
    const slot: 0 | 1 | 2 = hash > 0.84 ? 2 : hash > 0.48 ? 1 : 0;
    out.push({
      bx: Math.cos(theta) * radiusAtY,
      by: y,
      bz: Math.sin(theta) * radiusAtY,
      shell,
      phase: (i * 0.61803398875) % (Math.PI * 2),
      size: isInner ? 0.95 : slot === 2 ? 1.3 : 1.1,
      colorSlot: slot,
    });
  }
  return out;
}

function buildGlowSprite(rgb: readonly [number, number, number]): HTMLCanvasElement | null {
  if (typeof document === 'undefined') return null;
  const sprite = document.createElement('canvas');
  sprite.width = 32;
  sprite.height = 32;
  const sctx = sprite.getContext('2d');
  if (!sctx) return null;
  const [r, g, b] = rgb;
  const grad = sctx.createRadialGradient(16, 16, 0.5, 16, 16, 16);
  grad.addColorStop(0, `rgba(${Math.min(255, r + 64)}, ${Math.min(255, g + 64)}, ${Math.min(255, b + 64)}, 1)`);
  grad.addColorStop(0.22, `rgba(${r}, ${g}, ${b}, 0.82)`);
  grad.addColorStop(0.52, `rgba(${r}, ${g}, ${b}, 0.14)`);
  grad.addColorStop(1, `rgba(${r}, ${g}, ${b}, 0)`);
  sctx.fillStyle = grad;
  sctx.fillRect(0, 0, 32, 32);
  return sprite;
}

@Component({
  selector: 'jarvis-particle-sphere, jarvis-orb',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      #host
      class="sphere-stage"
      [class]="size()"
      [attr.data-state]="state()"
      [attr.data-reduced]="reduced()"
      role="img"
      [attr.aria-label]="ariaLabel()">
      <div class="sphere-backdrop" aria-hidden="true"></div>
      <canvas #canvas class="sphere-canvas" aria-hidden="true"></canvas>
    </div>
  `,
  styles: `
    .sphere-stage {
      position: relative;
      display: grid;
      place-items: center;
      flex: none;
      border-radius: 50%;
      user-select: none;
    }

    .sphere-stage.sm {
      width: 38px;
      height: 38px;
    }

    .sphere-stage.md {
      width: 92px;
      height: 92px;
    }

    .sphere-stage.lg {
      width: 212px;
      height: 212px;
    }

    .sphere-stage.xl {
      width: 260px;
      height: 260px;
    }

    .sphere-stage.focus {
      width: clamp(280px, 38vh, 344px);
      height: clamp(280px, 38vh, 344px);
    }

    @media (max-height: 690px), (max-width: 720px) {
      .sphere-stage.focus {
        width: 228px;
        height: 228px;
      }
    }

    .sphere-backdrop {
      position: absolute;
      inset: -6%;
      border-radius: 50%;
      pointer-events: none;
      background: radial-gradient(
        closest-side circle at 50% 50%,
        rgba(56, 189, 248, 0.18),
        rgba(139, 92, 246, 0.08) 52%,
        transparent 92%
      );
      transition: background 360ms ease, opacity 360ms ease, transform 360ms ease;
    }

    .sphere-stage[data-state='thinking'] .sphere-backdrop {
      background: radial-gradient(
        closest-side circle at 50% 50%,
        rgba(96, 165, 250, 0.22),
        rgba(139, 92, 246, 0.12) 54%,
        transparent 92%
      );
    }

    .sphere-stage[data-state='executing'] .sphere-backdrop {
      background: radial-gradient(
        closest-side circle at 50% 50%,
        rgba(45, 212, 191, 0.24),
        rgba(56, 189, 248, 0.11) 56%,
        transparent 92%
      );
    }

    .sphere-stage[data-state='speaking'] .sphere-backdrop {
      background: radial-gradient(
        closest-side circle at 50% 50%,
        rgba(167, 139, 250, 0.24),
        rgba(56, 189, 248, 0.12) 54%,
        transparent 92%
      );
    }

    .sphere-stage[data-state='offline'] .sphere-backdrop {
      background: radial-gradient(
        closest-side circle at 50% 50%,
        rgba(245, 158, 11, 0.1),
        transparent 86%
      );
      opacity: 0.65;
    }

    .sphere-stage[data-state='error'] .sphere-backdrop {
      background: radial-gradient(
        closest-side circle at 50% 50%,
        rgba(248, 113, 113, 0.12),
        transparent 86%
      );
      opacity: 0.75;
    }

    .sphere-canvas {
      position: relative;
      z-index: 1;
      width: 100%;
      height: 100%;
      display: block;
      pointer-events: none;
    }
  `,
})
export class ParticleSphere {
  private readonly destroy = inject(DestroyRef);
  private readonly canvasRef = viewChild<ElementRef<HTMLCanvasElement>>('canvas');
  private readonly hostRef = viewChild<ElementRef<HTMLElement>>('host');

  readonly state = input<AiVisualState>('idle');
  readonly size = input<ParticleSphereSize>('lg');
  readonly quality = input<ParticleSphereQuality>('auto');

  private readonly systemReduced = signal(
    typeof window !== 'undefined' && typeof window.matchMedia === 'function'
      ? window.matchMedia('(prefers-reduced-motion: reduce)').matches
      : false,
  );
  private readonly docHidden = signal(typeof document !== 'undefined' ? document.hidden : false);
  private readonly inViewport = signal(true);

  readonly reduced = computed(() => {
    const q = this.quality();
    if (q === 'reduced') return true;
    if (q === 'high') return false;
    return this.systemReduced();
  });

  readonly ariaLabel = computed(() => ARIA_LABELS[this.state()]);

  private rafId: number | null = null;
  private lastTick = 0;
  private elapsed = 0;
  private rotY = 0;
  private rotX = 0.24;
  private curRotYSpeed = 0.24;
  private curRotXSpeed = 0.08;
  private curTurb = 0.025;
  private curRipple = 0;
  private curPulseAmp = 0.022;
  private curPulseFreq = 1.4;
  private curAlpha = 0.9;
  private cachedPaletteKey: AiVisualState | null = null;
  private sprites: (HTMLCanvasElement | null)[] = [];
  private particles: Particle[] = [];
  private particleSizeKey: ParticleSphereSize | null = null;

  constructor() {
    if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
      const mql = window.matchMedia('(prefers-reduced-motion: reduce)');
      const onMotion = (e: MediaQueryListEvent) => this.systemReduced.set(e.matches);
      mql.addEventListener('change', onMotion);
      this.destroy.onDestroy(() => mql.removeEventListener('change', onMotion));
    }

    if (typeof document !== 'undefined') {
      const onVis = () => this.docHidden.set(document.hidden);
      document.addEventListener('visibilitychange', onVis);
      this.destroy.onDestroy(() => document.removeEventListener('visibilitychange', onVis));
    }

    effect((onCleanup) => {
      const el = this.hostRef()?.nativeElement;
      if (!el || typeof IntersectionObserver === 'undefined') return;
      const obs = new IntersectionObserver(
        (entries) => this.inViewport.set(entries.some((e) => e.isIntersecting)),
        { threshold: 0.05 },
      );
      obs.observe(el);
      onCleanup(() => obs.disconnect());
    });

    effect(() => {
      const sz = this.size();
      const st = this.state();
      const isReduced = this.reduced();
      const paused = this.docHidden() || !this.inViewport();
      const canvas = this.canvasRef()?.nativeElement;
      if (!canvas) return;

      if (this.particleSizeKey !== sz) {
        this.particles = createFibonacciParticles(PARTICLE_COUNTS[sz]);
        this.particleSizeKey = sz;
      }

      this.ensureSprites(st);

      if (isReduced || paused) {
        this.stopLoop();
        this.drawFrame(canvas, sz, st, true);
        return;
      }

      this.startLoop(canvas, sz);
    });

    this.destroy.onDestroy(() => this.stopLoop());
  }

  private ensureSprites(state: AiVisualState): void {
    if (this.cachedPaletteKey === state && this.sprites.length === 3) return;
    const cfg = STATE_CONFIGS[state];
    this.sprites = cfg.palette.map((rgb) => buildGlowSprite(rgb));
    this.cachedPaletteKey = state;
  }

  private startLoop(canvas: HTMLCanvasElement, sz: ParticleSphereSize): void {
    if (this.rafId !== null || typeof requestAnimationFrame === 'undefined') return;
    this.lastTick = performance.now();
    const tick = (now: number) => {
      const dt = Math.min(0.05, Math.max(0.001, (now - this.lastTick) / 1000));
      this.lastTick = now;
      this.stepPhysics(dt, this.state());
      this.drawFrame(canvas, sz, this.state(), false);
      this.rafId = requestAnimationFrame(tick);
    };
    this.rafId = requestAnimationFrame(tick);
  }

  private stopLoop(): void {
    if (this.rafId !== null && typeof cancelAnimationFrame !== 'undefined') {
      cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
  }

  private stepPhysics(dt: number, state: AiVisualState): void {
    const target = STATE_CONFIGS[state];
    const blend = Math.min(1, dt * 4.5);
    this.curRotYSpeed += (target.rotY - this.curRotYSpeed) * blend;
    this.curRotXSpeed += (target.rotX - this.curRotXSpeed) * blend;
    this.curTurb += (target.turbulence - this.curTurb) * blend;
    this.curRipple += (target.ripple - this.curRipple) * blend;
    this.curPulseAmp += (target.pulseAmp - this.curPulseAmp) * blend;
    this.curPulseFreq += (target.pulseFreq - this.curPulseFreq) * blend;
    this.curAlpha += (target.alpha - this.curAlpha) * blend;

    this.elapsed += dt;
    this.rotY += this.curRotYSpeed * dt;
    this.rotX += this.curRotXSpeed * dt * 0.45;
  }

  private drawFrame(
    canvas: HTMLCanvasElement,
    sz: ParticleSphereSize,
    state: AiVisualState,
    staticSnapshot: boolean,
  ): void {
    const cssSize = SIZE_PX[sz];
    const dpr = typeof window !== 'undefined' ? Math.min(2, window.devicePixelRatio || 1) : 1;
    const pxSize = Math.round(cssSize * dpr);
    if (canvas.width !== pxSize || canvas.height !== pxSize) {
      canvas.width = pxSize;
      canvas.height = pxSize;
    }

    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, cssSize, cssSize);

    const cfg = STATE_CONFIGS[state];
    const cx = cssSize / 2;
    const cy = cssSize / 2;
    const baseRadius = cssSize * 0.35;
    const t = staticSnapshot ? 0.8 : this.elapsed;

    const turb = staticSnapshot ? 0 : this.curTurb;
    const ripple = staticSnapshot ? 0 : this.curRipple;
    const pulse = staticSnapshot
      ? 1
      : 1 +
        Math.sin(t * this.curPulseFreq) * this.curPulseAmp +
        (state === 'speaking' ? Math.sin(t * 14.2) * (this.curPulseAmp * 0.45) : 0);

    const ry = staticSnapshot ? 0.55 : this.rotY;
    const rx = staticSnapshot ? 0.24 : 0.22 + Math.sin(this.rotX) * 0.18;
    const cosY = Math.cos(ry);
    const sinY = Math.sin(ry);
    const cosX = Math.cos(rx);
    const sinX = Math.sin(rx);
    const alphaScale = staticSnapshot ? cfg.alpha : this.curAlpha;

    const projected: { x: number; y: number; z: number; size: number; slot: 0 | 1 | 2; a: number }[] = [];
    const len = this.particles.length;

    for (let i = 0; i < len; i++) {
      const p = this.particles[i];

      let rad = p.shell * pulse;
      if (turb > 0.001) {
        rad += Math.sin(p.phase + t * 3.1 + p.by * 4.2) * turb;
        rad += Math.cos(p.phase * 1.7 + t * 2.4 + p.bx * 3.8) * (turb * 0.6);
      }
      if (ripple > 0.005) {
        const wave = Math.sin(p.by * 7.5 - t * 6.5);
        if (wave > 0.3) rad += (wave - 0.3) * ripple;
      }

      const px = p.bx * rad;
      const py = p.by * rad;
      const pz = p.bz * rad;

      // Rotate Y then X
      const x1 = px * cosY - pz * sinY;
      const z1 = px * sinY + pz * cosY;
      const y2 = py * cosX - z1 * sinX;
      const z2 = py * sinX + z1 * cosX;

      const perspective = 2.6 / (2.6 - z2 * 0.72);
      const sx = cx + x1 * baseRadius * perspective;
      const sy = cy + y2 * baseRadius * perspective;
      const depthNorm = (z2 + 1.2) / 2.4;
      const clampedDepth = depthNorm < 0 ? 0 : depthNorm > 1 ? 1 : depthNorm;
      const ptSize =
        p.size *
        (sz === 'sm' ? 1.45 : sz === 'md' ? 1.85 : sz === 'lg' ? 2.15 : sz === 'xl' ? 2.3 : 2.65) *
        perspective *
        (0.68 + clampedDepth * 0.55);
      const alpha = alphaScale * (0.24 + clampedDepth * 0.76);

      projected.push({ x: sx, y: sy, z: z2, size: ptSize, slot: p.colorSlot, a: alpha });
    }

    // Back-to-front depth sort
    projected.sort((a, b) => a.z - b.z);

    // Subtle speaking / executing equatorial wave ring in high-quality active states
    if (!staticSnapshot && (state === 'speaking' || state === 'executing')) {
      const ringR = baseRadius * (state === 'executing' ? 1.08 + (Math.sin(t * 5) + 1) * 0.07 : 1.05 + Math.sin(t * 7.4) * 0.07);
      ctx.save();
      ctx.beginPath();
      ctx.ellipse(cx, cy, ringR, ringR * 0.34, 0.14, 0, Math.PI * 2);
      ctx.strokeStyle =
        state === 'executing'
          ? `rgba(45, 212, 191, ${0.18 + Math.sin(t * 5) * 0.08})`
          : `rgba(167, 139, 250, ${0.2 + Math.sin(t * 7.4) * 0.09})`;
      ctx.lineWidth = sz === 'lg' || sz === 'xl' || sz === 'focus' ? 1.4 : 1;
      ctx.stroke();
      ctx.restore();
    }

    for (let i = 0; i < projected.length; i++) {
      const pt = projected[i];
      const sprite = this.sprites[pt.slot];
      if (!sprite) continue;
      const drawR = pt.size * 2.2;
      ctx.globalAlpha = pt.a > 1 ? 1 : pt.a < 0 ? 0 : pt.a;
      ctx.drawImage(sprite, pt.x - drawR, pt.y - drawR, drawR * 2, drawR * 2);
    }
    ctx.globalAlpha = 1;
  }
}

