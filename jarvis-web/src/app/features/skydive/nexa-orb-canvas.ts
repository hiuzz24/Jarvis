import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  inject,
  input,
  NgZone,
  viewChild,
} from '@angular/core';
import { OrbVisualMode } from '../../core/skydive/skydive-model';

/**
 * Exact High-DPI Canvas rendering of NEXA's glossy black glass orb with two deep
 * teal-navy pill eyes, white specular highlights, internal purple/cyan aurora,
 * natural 3–5s blinking, smooth gaze tracking, and breathing state aura.
 */
@Component({
  selector: 'nexa-orb-canvas',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <span class="orb-wrap" [style.width.px]="size()" [style.height.px]="size()">
      @if (showAura()) {
        <span class="orb-aura" [class]="'orb-aura aura-' + mode()" aria-hidden="true"></span>
      }
      <canvas
        #canvas
        [attr.width]="pixelSize()"
        [attr.height]="pixelSize()"
        class="orb-canvas"
        (contextmenu)="$event.preventDefault()"
        (dragstart)="$event.preventDefault()"
        aria-hidden="true"></canvas>
    </span>
  `,
  styles: `
    :host {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      line-height: 0;
    }
    .orb-wrap {
      position: relative;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      border-radius: 999px;
      transition: width 0.28s cubic-bezier(0.22, 1, 0.36, 1), height 0.28s cubic-bezier(0.22, 1, 0.36, 1);
    }
    .orb-canvas {
      user-select: none;
      -webkit-user-drag: none;
      touch-action: none;
      width: 100%;
      height: 100%;
      border-radius: 999px;
      display: block;
      position: relative;
      z-index: 2;
    }
    @keyframes auraBreathe {
      0%, 100% { transform: scale(1); opacity: 0.44; }
      50% { transform: scale(1.18); opacity: 0.88; }
    }
    .orb-aura {
      position: absolute;
      inset: -4px;
      border-radius: 999px;
      pointer-events: none;
      opacity: 0;
      z-index: 1;
      transition: opacity 0.25s ease, box-shadow 0.25s ease;
    }
    .orb-aura.aura-listening {
      opacity: 1;
      box-shadow: 0 0 0 2px rgba(56, 189, 248, 0.48), 0 0 18px rgba(56, 189, 248, 0.38);
      animation: auraBreathe 2.4s ease-in-out infinite;
    }
    .orb-aura.aura-executing {
      opacity: 1;
      box-shadow: 0 0 0 2px rgba(20, 184, 166, 0.56), 0 0 20px rgba(20, 184, 166, 0.45);
      animation: auraBreathe 1.25s ease-in-out infinite;
    }
    .orb-aura.aura-approval {
      opacity: 1;
      box-shadow: 0 0 0 2px rgba(245, 158, 11, 0.62), 0 0 18px rgba(245, 158, 11, 0.44);
      animation: auraBreathe 1.6s ease-in-out infinite;
    }
  `,
})
export class NexaOrbCanvasComponent {
  readonly mode = input<OrbVisualMode>('listening');
  readonly size = input<number>(48);
  readonly showAura = input<boolean>(true);
  readonly gazeX = input<number>(0);
  readonly gazeY = input<number>(0);
  readonly audioLevel = input<number | null>(null);
  readonly completed = input<boolean>(false);
  readonly pixelSize = input<number>(144);

  private readonly canvas = viewChild.required<ElementRef<HTMLCanvasElement>>('canvas');
  private readonly zone = inject(NgZone);
  private readonly destroy = inject(DestroyRef);

  private raf = 0;
  private animTime = 0;
  private blinkProgress = 0;
  private nextBlinkAt = 0;
  private currentLookX = 0;
  private currentLookY = 0;
  private mouseLookX = 0;
  private mouseLookY = 0;

  constructor() {
    afterNextRender(() => {
      const ctx = this.canvas().nativeElement.getContext('2d');
      if (!ctx) return;
      this.nextBlinkAt = performance.now() + 3400;

      const onMove = (e: MouseEvent) => {
        if (this.mode() === 'executing') return;
        const rect = this.canvas().nativeElement.getBoundingClientRect();
        const ox = rect.left + rect.width / 2;
        const oy = rect.top + rect.height / 2;
        this.mouseLookX = Math.max(-1, Math.min(1, (e.clientX - ox) / 360));
        this.mouseLookY = Math.max(-1, Math.min(1, (e.clientY - oy) / 360));
      };
      window.addEventListener('mousemove', onMove, { passive: true });

      this.zone.runOutsideAngular(() => {
        const tick = (now: number) => {
          const state = this.mode();
          const speed = state === 'listening' || state === 'executing' ? 0.05 : 0.022;
          this.animTime += speed;

          if (now >= this.nextBlinkAt) {
            const elapsed = now - this.nextBlinkAt;
            const duration = 165;
            if (elapsed < duration) {
              this.blinkProgress = Math.sin((elapsed / duration) * Math.PI);
            } else {
              this.blinkProgress = 0;
              this.nextBlinkAt = now + 3000 + Math.random() * 2000;
            }
          }

          const targetX = state === 'executing' || this.gazeX() !== 0 ? this.gazeX() : this.mouseLookX;
          const targetY = state === 'executing' || this.gazeY() !== 0 ? this.gazeY() : this.mouseLookY;
          this.currentLookX += (targetX - this.currentLookX) * 0.14;
          this.currentLookY += (targetY - this.currentLookY) * 0.14;

          this.render(ctx, this.canvas().nativeElement.width, state);
          this.raf = requestAnimationFrame(tick);
        };
        this.raf = requestAnimationFrame(tick);
      });

      this.destroy.onDestroy(() => {
        cancelAnimationFrame(this.raf);
        window.removeEventListener('mousemove', onMove);
      });
    });
  }

  private render(ctx: CanvasRenderingContext2D, size: number, state: OrbVisualMode): void {
    const cx = size / 2;
    const cy = size / 2;
    const r = size * 0.465;

    ctx.clearRect(0, 0, size, size);
    ctx.save();
    ctx.beginPath();
    ctx.arc(cx, cy, r, 0, Math.PI * 2);
    ctx.clip();

    // 1. Glossy deep obsidian glass body
    const bg = ctx.createRadialGradient(cx, cy, r * 0.08, cx, cy, r);
    bg.addColorStop(0, '#0a0f1a');
    bg.addColorStop(0.76, '#05070c');
    bg.addColorStop(1, '#020305');
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, size, size);

    // 2. Internal purple-lavender & cyan aurora
    const drift = Math.sin(this.animTime * 1.35) * 0.045;
    const rawAudio = this.audioLevel();
    const audioBoost = typeof rawAudio === 'number' && Number.isFinite(rawAudio) ? Math.max(0, Math.min(1, rawAudio)) * 0.14 : 0;
    const boost = (state === 'listening' || state === 'executing' ? 0.09 : 0) + audioBoost;

    const lx = cx - r * (0.28 + Math.sin(this.animTime * 0.9) * 0.04);
    const ly = cy + r * (0.1 + Math.cos(this.animTime * 0.85) * 0.04);
    const leftGlow = ctx.createRadialGradient(lx, ly, r * 0.04, lx, ly, r * (0.78 + drift + boost));
    leftGlow.addColorStop(0, 'rgba(139, 128, 249, 0.94)');
    leftGlow.addColorStop(0.52, 'rgba(167, 139, 250, 0.46)');
    leftGlow.addColorStop(1, 'rgba(139, 128, 249, 0)');
    ctx.fillStyle = leftGlow;
    ctx.fillRect(0, 0, size, size);

    const rx = cx + r * (0.31 + Math.cos(this.animTime * 0.95) * 0.04);
    const ry = cy + r * (0.04 + Math.sin(this.animTime * 0.8) * 0.04);
    const rightGlow = ctx.createRadialGradient(rx, ry, r * 0.04, rx, ry, r * (0.8 + drift + boost));
    rightGlow.addColorStop(0, 'rgba(34, 211, 238, 0.95)');
    rightGlow.addColorStop(0.48, 'rgba(56, 189, 248, 0.52)');
    rightGlow.addColorStop(1, 'rgba(56, 189, 248, 0)');
    ctx.fillStyle = rightGlow;
    ctx.fillRect(0, 0, size, size);

    // Ice-white core behind eyes
    const core = ctx.createRadialGradient(cx, cy + r * 0.06, r * 0.02, cx, cy + r * 0.06, r * (0.58 + boost * 0.5));
    core.addColorStop(0, 'rgba(242, 250, 255, 0.98)');
    core.addColorStop(0.55, 'rgba(186, 230, 253, 0.74)');
    core.addColorStop(1, 'rgba(186, 230, 253, 0)');
    ctx.fillStyle = core;
    ctx.fillRect(0, 0, size, size);

    // 3. Two vertical deep teal-navy pill eyes
    const isCompleted = this.completed() && state !== 'executing' && state !== 'approval';
    const bounce = state === 'listening' || state === 'executing' ? Math.sin(this.animTime * 4.4) * (r * 0.04) : 0;
    const gx = this.currentLookX * r * 0.13;
    const gy = this.currentLookY * r * 0.09 + bounce;

    const spacing = r * 0.285;
    const eyeW = r * 0.215;
    const eyeMaxH = r * (isCompleted ? 0.28 : 0.375);
    const eyeH = Math.max(eyeW * 0.2, eyeMaxH * (1 - this.blinkProgress * 0.92));

    for (const side of [-1, 1]) {
      const ex = cx + side * spacing + gx;
      const ey = cy + r * 0.04 + gy;
      ctx.save();
      ctx.beginPath();
      ctx.roundRect(ex - eyeW / 2, ey - eyeH / 2, eyeW, eyeH, eyeW / 2);
      const eyeGrad = ctx.createLinearGradient(ex, ey - eyeH / 2, ex, ey + eyeH / 2);
      eyeGrad.addColorStop(0, '#1f6f91');
      eyeGrad.addColorStop(0.58, '#0c3c59');
      eyeGrad.addColorStop(1, '#061a29');
      ctx.fillStyle = eyeGrad;
      ctx.fill();

      if (this.blinkProgress < 0.52) {
        ctx.fillStyle = 'rgba(255, 255, 255, 0.95)';
        ctx.beginPath();
        ctx.arc(ex - eyeW * 0.17, ey - eyeH * 0.23, eyeW * 0.17, 0, Math.PI * 2);
        ctx.fill();
      }
      ctx.restore();
    }

    // 4. Curved top glass highlight
    const dome = ctx.createLinearGradient(cx, cy - r, cx, cy - r * 0.24);
    dome.addColorStop(0, 'rgba(255, 255, 255, 0.44)');
    dome.addColorStop(0.62, 'rgba(255, 255, 255, 0.12)');
    dome.addColorStop(1, 'rgba(255, 255, 255, 0)');
    ctx.fillStyle = dome;
    ctx.beginPath();
    ctx.ellipse(cx, cy - r * 0.56, r * 0.63, r * 0.29, 0, 0, Math.PI * 2);
    ctx.fill();

    ctx.restore();

    // 5. Outer dark rim
    ctx.beginPath();
    ctx.arc(cx, cy, r, 0, Math.PI * 2);
    ctx.strokeStyle = 'rgba(71, 85, 105, 0.55)';
    ctx.lineWidth = Math.max(1.5, size * 0.025);
    ctx.stroke();
  }
}
