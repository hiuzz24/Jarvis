
import { NgTemplateOutlet } from '@angular/common';
import { afterNextRender, afterRenderEffect, ChangeDetectionStrategy, Component, computed, DestroyRef, ElementRef,
  HostListener, inject, signal, viewChild } from '@angular/core';
import { OrbDeck } from './ambient';
import { LiquidOrb } from './liquid-orb';
import { isDrag, MORPH_MS, snapOrb } from './orb-model';
import { ambientHostLayer, ambientSize, AmbientWindowSize, ambientLayout, shouldStartAmbientDrag } from './ambient-model';

@Component({
  selector: 'nexa-ambient-shell',
  imports: [LiquidOrb, NgTemplateOutlet],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="ambient-stage" [class.browser-stage]="!state.orbHost"
      [attr.data-layer]="deck.visible() ? deck.layer() : 'hidden'"
      [attr.data-phase]="deck.phase()" (pointerdown)="outside($event)"
      [style.--orb-c1]="deck.palette().c1" [style.--orb-c2]="deck.palette().c2"
      [style.--orb-c3]="deck.palette().c3" [style.--orb-dot]="deck.palette().dot">
      <section id="nexa-panel" class="glass-panel" [hidden]="!deck.visible() || (!deck.open() && !deck.hasDecision())"
        role="region" aria-label="Bảng điều khiển NEXA"
        [class.card]="!deck.open()" [class.glow]="deck.open()" [class.badge-card]="deck.badge()"]
        [style.left.px]="geometry().left" [style.top.px]="geometry().top"
        [style.bottom.px]="geometry().bottom" [style.max-height.px]="geometry().room">
        <div class="surface-content" #glass><ng-content /></div>
      </section>
      <div class="orb-surface" [hidden]="!deck.visible()"
        [style.top.px]="geometry().y" [style.left.px]="geometry().dockX">
        <nexa-orb [phase]="deck.phase()" [expanded]="!deck.compact()"
          (pointerdown)="press($event)" (pointermove)="move($event)"
          (pointerup)="release($event)" (pointercancel)="cancel()"
          (keydown.arrowup)="expand($event)" (activate)="activate($event)" />
        <button type="button" class="dismiss-session" title="Ẩn NEXA" aria-label="Ẩn NEXA" (click)="state.hideAmbientWindow()">×</button>
      </div>
      <div #status class="status-surface" [hidden]="!deck.visible()"
        [style.left.px]="geometry().dockX" [style.top.px]="geometry().statusY"
        [style.max-width.px]="geometry().statusWidth">
        <ng-container [ngTemplateOutlet]="deck.status()" />
      </div>
      <div class="dock" [hidden]="!deck.visible() || deck.compact()"
        [style.top.px]="geometry().composerY" [style.left.px]="geometry().dockX">
        <div class="morph-shell" [class.is-panel]="deck.open()">
          <div class="pill-controls">
            <ng-container [ngTemplateOutlet]="deck.controls()" />
          </div>
        </div>
      </div>
      @if (!state.orbHost) {
        <aside class="web-tray" aria-label="Khay hệ thống mô phỏng">
          <button type="button" class="pin" [attr.aria-pressed]="deck.pinned()"
            title="Ghim quả cầu luôn nổi" (click)="togglePin()">Ghim</button>
          <button type="button" class="launch" (click)="deck.showPill()" title="Mở NEXA (Alt+Space)">
            <i></i>NEXA <kbd>Alt+Space</kbd>
          </button>
        </aside>
      }
    </div>
  `,
  styleUrl: './ambient-shell.scss',
})
export class AmbientShellComponent {
  readonly deck = inject(OrbDeck);
  readonly state = this.deck.state;
  private readonly glass = viewChild.required<ElementRef<HTMLElement>>('glass');
  private readonly status = viewChild<ElementRef<HTMLElement>>('status');
  private readonly contentRevision = signal(0);
  private readonly viewport = signal({w: innerWidth, h: innerHeight});
  private readonly anchor = signal<{x: number; y: number} | null>(null);
  private readonly nativeAnchor = signal<{x: number; below: boolean} | null>(null);
  private readonly detached = signal(false);
  private pointer?: { id: number; sx: number; sy: number; x: number; y: number };
  private dragged = false;

  readonly geometry = computed(() => {
    const {w,h} = this.viewport();
    const host = this.state.orbHost;
    const saved = this.anchor();
    const native = this.nativeAnchor();
    const x = host ? snapOrb(native?.x ?? w/2, w, false)
      : snapOrb(saved?.x ?? (this.state.ambientPosition() === 'bottom-right' ? w-52 : w/2), w, false);
    this.contentRevision();
    const statusHeight = this.status()?.nativeElement.offsetHeight ?? 0;
    return ambientLayout(w, h, x, saved?.y, host, host ? !!native?.below : this.state.ambientPosition() === 'top-center',
      !this.deck.compact(), this.deck.open(), statusHeight);

  });

  constructor() {
    const destroy = inject(DestroyRef);
    afterNextRender(() => {
      const element = this.glass().nativeElement;
      const observer = new ResizeObserver(() => {
        this.contentRevision.update(n => n + 1);
      });
      observer.observe(element);
      observer.observe(this.status()!.nativeElement);
      destroy.onDestroy(() => observer.disconnect());
    });
    let last = '';
    let previous: AmbientWindowSize | undefined;
    let shrink: ReturnType<typeof setTimeout> | undefined;
    let heldWidth = 0;
    let until = 0;
    let wasCompact = this.deck.compact();
    destroy.onDestroy(() => clearTimeout(shrink));
    afterRenderEffect(() => {
      if (!this.state.isDesktopShell() || !this.state.owner() || !this.state.nativeVisible()) {
        clearTimeout(shrink);
        last = ''; heldWidth = 0; until = 0;
        return;
      }
      const layer = ambientHostLayer(this.deck.layer(), this.status()!.nativeElement.offsetHeight);
      this.contentRevision();
      const measured = layer === 'card' ? Math.max(this.glass().nativeElement.offsetHeight, this.status()!.nativeElement.offsetHeight) + 2 : 0;
      const compact = this.deck.compact();
      const base = ambientSize(layer, measured, previous);
      const width = layer === 'card' && !compact ? 412 : base.width;
      const height = Math.max(base.height, !compact && layer !== "panel" ? 176 + this.status()!.nativeElement.offsetHeight : base.height);
      const position = this.state.ambientPosition();
      const frame = ambientLayout(width,height,width/2,undefined,true,position === 'top-center',!compact,this.deck.open(),
        this.status()!.nativeElement.offsetHeight);
      const orbTail = height-frame.y;
      const signature = [width,height,position,orbTail].join('/');
      if (signature === last) return;
      last = signature;
      previous = {width, height};
      // Keep enough room for both ends of the morph. Tighten the HWND only
      // after the controls disappear. A new pill or larger card cancels it.
      clearTimeout(shrink);
      if (compact && !wasCompact && !this.state.reducedMotion() && !this.state.systemReducedMotion()) {
        until = performance.now() + MORPH_MS;
      }
      wasCompact = compact;
      if (!compact) until = 0;
      const fit = () => {
        heldWidth = width;
        this.state.resizeAmbientWindow(width, height, position, orbTail);
      };
      const delay = until - performance.now();
      if (delay > 0 && heldWidth > width) {
        this.state.resizeAmbientWindow(heldWidth, height, position);
        shrink = setTimeout(fit, delay);
      } else fit();
    });
  }

  togglePin(): void {
    this.deck.pinned.update(pin => !pin);
    if (this.deck.pinned()) {
      this.deck.visible.set(true);
      this.deck.fold();
      this.deck.resting.set(true);
    } else if (!this.deck.hasCard()) this.deck.dismiss();
  }

  expand(event: Event): void {
    event.preventDefault();
    this.deck.open.set(true);
  }

  @HostListener('window:nexa-tray-state', ['$event'])
  summon(event: Event): void {
    if ((event as CustomEvent).detail?.mode === 'pill') this.detached.set(false);
  }

  @HostListener('window:nexa-anchor', ['$event'])
  onAnchor(event: Event): void {
    const p = (event as CustomEvent<{x: number; below: boolean}>).detail;
    if (this.state.orbHost && Number.isFinite(p?.x)) this.nativeAnchor.set(p);
  }

  @HostListener('window:resize')
  resize(): void { this.viewport.set({w: innerWidth, h: innerHeight}); }

  outside(event: PointerEvent): void {
    if (event.target === event.currentTarget && this.deck.visible()) this.deck.blur();
  }

  press(e: PointerEvent): void {
    if (this.pointer || !shouldStartAmbientDrag({
      supported: true, defaultPrevented: e.defaultPrevented,
      button: e.button, buttons: e.buttons, pointerType: e.pointerType, isPrimary: e.isPrimary,
      inDragZone: !!(e.target as Element).closest('nexa-orb'),
      inInteractiveControl: !!(e.target as Element).closest('input, textarea, select, a, [contenteditable]'),
      hasTextSelection: false,
    })) return;
    const {x,y} = this.geometry();
    this.dragged = false;
    this.pointer = {id:e.pointerId, sx:e.screenX, sy:e.screenY, x, y};
    // Capturing the original button keeps its native click and keyboard semantics.
    const button = (e.target as HTMLElement).closest('button');
    button?.setPointerCapture(e.pointerId);
  }

  move(e: PointerEvent): void {
    const p = this.pointer;
    if (!p || p.id !== e.pointerId) return;
    if ((e.buttons & 1) === 0) { this.cancel(); return; }
    const dx = e.screenX-p.sx, dy = e.screenY-p.sy;
    if (!this.dragged && !isDrag(dx, dy)) return;
    if (!this.dragged && this.state.orbHost) {
      this.dragged = true;
      this.pointer = undefined;
      if (this.state.supportsAmbientDrag()) {
        this.detached.set(true);
        this.state.setAmbientPosition('free-float');
        this.state.startAmbientDrag();
      }
      return;
    }
    this.dragged = true;
    this.anchor.set({x:snapOrb(p.x+dx,innerWidth,false), y:snapOrb(p.y+dy,innerHeight,false)});
  }

  release(e: PointerEvent): void {
    if (this.pointer?.id !== e.pointerId) return;
    if (this.dragged && !this.state.orbHost) {
      const {x,y} = this.geometry();
      this.anchor.set({x:snapOrb(x,innerWidth,true), y:snapOrb(y,innerHeight,true)});
    }
    this.pointer = undefined;
  }

  cancel(): void { this.pointer = undefined; this.dragged = true; }

  activate(e: MouseEvent): void {
    if (e.detail !== 0 && this.dragged) { e.preventDefault(); return; }
    if (this.deck.compact()) this.deck.showPill();
    else this.deck.showOrb();
  }
}
