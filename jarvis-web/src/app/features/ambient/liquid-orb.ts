import { afterNextRender, ChangeDetectionStrategy, Component, DestroyRef, effect, ElementRef, inject,
  input, NgZone, output, signal, untracked, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { OrbDeck } from './ambient';
import { OrbPhase, orbLabels } from './orb-model';
import { OrbMeter } from './orb-meter';

const TAU = 2 * Math.PI;
// Rotation speed, phase offset, horizontal/vertical radii and eccentricity.
const silk = [
  [1.15, 0, .96, .54, .20],
  [-1.45, 0, .88, .50, -.18],
  [.85, 2.1, .80, .46, .14],
  [-.70, 4.2, .72, .42, -.12],
] as const;

@Component({
  selector: 'nexa-orb',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <button type="button" class="orb-shell" aria-controls="focus-command" [attr.aria-expanded]="expanded()"
      [attr.aria-label]="'NEXA · ' + labels[phase()] + ' · Mở thanh lệnh'"
      title="Mở thanh lệnh · Kéo để di chuyển · ↑ mở bảng"
      (click)="activate.emit($event)">
      <canvas #canvas aria-hidden="true"></canvas>
      <span class="sr-only" role="status">{{labels[phase()]}}</span>
    </button>
  `,
  styleUrl: './liquid-orb.scss',
})
export class LiquidOrb {
  readonly phase = input.required<OrbPhase>();
  readonly expanded = input(false);
  readonly activate = output<MouseEvent>();
  readonly labels = orbLabels;
  private readonly canvas = viewChild.required<ElementRef<HTMLCanvasElement>>('canvas');
  private readonly deck = inject(OrbDeck);
  private readonly state = this.deck.state;
  private readonly zone = inject(NgZone);
  private readonly pageActive = signal(!document.hidden);
  private ctx: CanvasRenderingContext2D | null = null;
  private meter?: OrbMeter;
  private angle = 0;
  private last = 0;
  private drawnAt = 0;
  private frame = 0;
  private typing = 0;
  private shock = 0;
  private mic = 0;

  constructor() {
    const clean = inject(DestroyRef);
    this.deck.typing.pipe(takeUntilDestroyed()).subscribe(() => {
      this.typing = Math.min(1, this.typing + .55);
    });
    const visibility = () => this.pageActive.set(!document.hidden);
    afterNextRender(() => {
      this.ctx = this.canvas().nativeElement.getContext('2d');
      this.restart();
      document.addEventListener('visibilitychange', visibility);
      window.addEventListener('resize', this.restart);
    });
    effect(() => {
      if (!this.expanded()) this.shock = 1;
    });
    effect(cleanup => {
      if (!this.state.trayHost || '__nexaOfflinePreview' in window || !this.state.localOrbMeter() ||
          !this.deck.manualMic() || !this.state.listeningActive() || !this.state.nativeVisible() ||
          !this.pageActive() || this.state.systemReducedMotion() || this.state.reducedMotion()) return;
      const meter = this.meter = new OrbMeter();
      void meter.start();
      cleanup(() => { meter.stop(); this.meter = undefined; });
    });
    effect(() => {
      this.phase();
      this.state.reducedMotion();
      this.state.systemReducedMotion();
      this.state.nativeVisible();
      this.pageActive();
      untracked(this.restart);
    });
    clean.onDestroy(() => {
      cancelAnimationFrame(this.frame);
      document.removeEventListener('visibilitychange', visibility);
      window.removeEventListener('resize', this.restart);
    });
  }

  private readonly restart = () => this.zone.runOutsideAngular(() => {
    cancelAnimationFrame(this.frame);
    if (!this.ctx || document.hidden || !this.state.nativeVisible()) return;
    const size = Math.round(60 * (window.devicePixelRatio || 1));
    if (this.ctx.canvas.width !== size || this.ctx.canvas.height !== size) {
      this.ctx.canvas.width = this.ctx.canvas.height = size;
      this.ctx.setTransform(size / 60, 0, 0, size / 60, 0, 0);
    }
    this.last = this.drawnAt = 0;
    this.draw(performance.now());
  });

  private readonly draw = (now: number) => {
    const c = this.ctx;
    if (!c || document.hidden || !this.state.nativeVisible()) return;
    const reduced = this.state.systemReducedMotion() || this.state.reducedMotion();
    if (!reduced) this.frame = requestAnimationFrame(this.draw);
    const step = 1000 / 60;
    const elapsed = this.last ? now - this.last : step;
    if (elapsed < step - .6) return;
    this.last = now - (elapsed >= step ? elapsed % step : 0);
    const st = this.deck.palette();
    const dt = Math.min((this.drawnAt ? now - this.drawnAt : step) / 1000, .05);
    this.drawnAt = now;
    this.angle += reduced ? 0 : dt * (st.speed + this.shock * 2.2);
    this.typing *= reduced ? 0 : .9 ** (dt * 60);
    this.shock *= reduced ? 0 : .93 ** (dt * 60);
    const level = this.phase() === 'listening' ? this.meter?.level() ?? this.state.audioLevel() ?? 0 : 0;
    this.mic = reduced ? 0 : this.mic + (level - this.mic) * (level > this.mic ? .55 : .16);
    const breathe = reduced ? 0 : Math.sin(this.angle * 2.1) * .032;
    const r = Math.min(29.9, 27.5 * (1 + breathe + this.typing * .07 + this.mic * .14));
    c.clearRect(0, 0, 60, 60);
    c.save();
    c.beginPath();
    c.arc(30, 30, r, 0, TAU);
    c.clip();
    const bg = c.createRadialGradient(30, 30, 2, 30, 30, r);
    bg.addColorStop(0, 'rgb(17,24,39)');
    bg.addColorStop(1, 'rgb(2,6,23)');
    c.fillStyle = bg;
    c.fillRect(0, 0, 60, 60);
    c.globalCompositeOperation = 'screen';
    for (let i = 0; i < silk.length; i++) {
      const [speed, offset, rx, ry, ox] = silk[i];
      const color = i === 1 ? st.c2 : i === 2 ? st.c3 : st.c1;
      c.save();
      c.translate(30, 30);
      c.rotate(this.angle * speed + offset);
      const g = c.createRadialGradient(ox*r, 0, r*.04, ox*r, 0, rx*r);
      g.addColorStop(0, color);
      g.addColorStop(.62, color + '88');
      g.addColorStop(1, 'transparent');
      c.fillStyle = g;
      c.beginPath();
      c.ellipse(ox*r, 0, rx*r, ry*r, 0, 0, TAU);
      c.fill();
      c.restore();
    }
    const radius = r * (.44 + this.typing * .22 + this.shock * .25 + this.mic * .14);
    const core = c.createRadialGradient(30, 30, 0, 30, 30, radius);
    core.addColorStop(0, 'rgba(255,255,255,.95)');
    core.addColorStop(.45, st.c1 + 'bb');
    core.addColorStop(1, 'transparent');
    c.fillStyle = core;
    c.beginPath();
    c.arc(30, 30, radius, 0, TAU);
    c.fill();
    c.globalCompositeOperation = 'source-over';
    const spec = c.createLinearGradient(30, 30-r, 30, 30-r*.05);
    spec.addColorStop(0, 'rgba(255,255,255,.58)');
    spec.addColorStop(1, 'rgba(255,255,255,0)');
    c.fillStyle = spec;
    c.beginPath();
    c.ellipse(30, 30-r*.48, r*.58, r*.27, 0, 0, TAU);
    c.fill();
    c.restore();
    c.beginPath();
    c.arc(30, 30, r-.5, 0, TAU);
    c.strokeStyle = 'rgba(255,255,255,.42)';
    c.lineWidth = 1;
    c.stroke();
  };
}
