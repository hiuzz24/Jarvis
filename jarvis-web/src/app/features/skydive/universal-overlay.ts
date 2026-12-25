import {
  AfterViewInit,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  HostListener,
  inject,
  signal,
  viewChildren,
} from '@angular/core';
import {
  buildCirclePath,
  buildCurvedArrowPath,
  NoteTheme,
  OverlayNote,
  OverlayShape,
} from '../../core/skydive/skydive-model';
import { layoutNote, movedNote, NoteLifetimes, NotePlacement, NotePoint, notePreview } from '../../core/skydive/overlay-lifecycle';
import { OverlayBridgeService } from '../../core/services/overlay-bridge';

const MOVED_KEY = 'nexa-note-position';
function readMoved(): NotePoint | null {
  try {
    const at = JSON.parse(localStorage.getItem(MOVED_KEY) ?? 'null') as NotePoint | null;
    return at && [at.x, at.y].every((v) => v >= 0 && v <= 1) ? { x: at.x, y: at.y } : null;
  } catch { return null; }
}

/**
 * Fullscreen transparent click-through Universal Screen Overlay.
 * Replaces legacy chat reply boxes by rendering smooth SVG annotations,
 * hover-interactive on-screen notes (× delete + 3 theme dots), and a 60 FPS
 * virtual cursor directly over the Windows screen.
 */
@Component({
  selector: 'nexa-universal-overlay',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="overlay-root" aria-live="polite">
      <svg class="overlay-svg" aria-hidden="true">
        @for (s of renderedShapes(); track s.id) {
          @if (s.kind === 'circle') {
            <path
              class="svg-draw"
              [attr.d]="s.path"
              fill="rgba(14, 165, 233, 0.06)"
              [attr.stroke]="s.color"
              stroke-width="2.4"
              stroke-linecap="round"
              stroke-linejoin="round" />
          } @else if (s.kind === 'box') {
            <rect
              class="svg-draw"
              [attr.x]="s.x"
              [attr.y]="s.y"
              [attr.width]="s.w"
              [attr.height]="s.h"
              rx="10"
              fill="rgba(14, 165, 233, 0.06)"
              [attr.stroke]="s.color"
              stroke-width="2.4" />
          } @else if (s.kind === 'arrow') {
            <path
              class="svg-draw"
              [attr.d]="s.path"
              fill="none"
              [attr.stroke]="s.color"
              stroke-width="2"
              stroke-linecap="round" />
            <path
              class="svg-draw"
              [attr.d]="s.head"
              fill="none"
              [attr.stroke]="s.color"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round" />
          }
        }
      </svg>

      @for (note of bridge.scene().notes; track note.id) {
        <div
          #noteEl
          [attr.data-id]="note.id"
          class="skydive-note visible"
          [class]="'skydive-note visible theme-' + note.theme"
          [style.left.px]="position(note).x"
          [style.top.px]="position(note).y"
          [style.max-height.px]="position(note).maxHeight"
          title="Kéo để dời, bấm đúp để về cạnh Orb"
          [class.dragging]="dragging()"
          (pointerdown)="startDrag($event, note)"
          (pointermove)="drag($event)"
          (pointerup)="endDrag()"
          (lostpointercapture)="endDrag()"
          (dblclick)="resetPosition($event)"
          (mouseenter)="pause(note)"
          (mouseleave)="resume(note)"
          (focusin)="pause(note)"
          (focusout)="resume(note)">
          <button
            type="button"
            class="note-hover-controls note-close"
            title="Đóng ghi chú"
            aria-label="Đóng ghi chú"
            (click)="dismiss(note.id)">
            ×
          </button>

          <div class="note-hover-controls note-themes" role="group" aria-label="Thao tác ghi chú">
            <button
              type="button"
              class="note-action-btn"
              [title]="pinned().has(note.id) ? 'Bỏ ghim ghi chú' : 'Ghim ghi chú'"
              [attr.aria-label]="pinned().has(note.id) ? 'Bỏ ghim ghi chú' : 'Ghim ghi chú'"
              (click)="togglePin(note)">
              {{ pinned().has(note.id) ? 'Bỏ ghim' : 'Ghim' }}
            </button>
            <button
              type="button"
              class="note-action-btn"
              title="Sao chép nội dung"
              aria-label="Sao chép nội dung"
              (click)="copyNote(note)">
              {{ copiedId() === note.id ? 'Đã chép' : 'Chép' }}
            </button>
            <button
              type="button"
              class="dot light"
              title="Nền sáng"
              aria-label="Nền sáng"
              (click)="setTheme(note.id, 'light')"></button>
            <button
              type="button"
              class="dot dark"
              title="Nền tối"
              aria-label="Nền tối"
              (click)="setTheme(note.id, 'dark')"></button>
            <button
              type="button"
              class="dot amber"
              title="Nền vàng ấm"
              aria-label="Nền vàng ấm"
              (click)="setTheme(note.id, 'amber')"></button>
          </div>

          <div class="note-content">
            <p class="note-body">{{ expanded().has(note.id) ? note.text : preview(note).summary }}</p>
            @if (preview(note).hasDetails) {
              <button type="button" class="note-details"
                [attr.aria-expanded]="expanded().has(note.id)"
                (click)="toggleDetails(note)">
                {{ expanded().has(note.id) ? 'Thu gọn' : 'Chi tiết' }}
              </button>
            }
          </div>
        </div>
      }

      @if (bridge.scene().cursor.visible && !bridge.scene().cursor.stale) {
        <div
          class="virtual-cursor active"
          [style.transform]="'translate(' + bridge.scene().cursor.x + 'px, ' + bridge.scene().cursor.y + 'px)'"
          aria-hidden="true">
          <div class="cursor-ripple" [class.ping]="bridge.scene().cursor.clicking"></div>
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" class="cursor-svg">
            <path d="M4 3L19 11.5L11.8 13.4L9.2 20.5L4 3Z" fill="#0f172a" stroke="#ffffff" stroke-width="1.8" stroke-linejoin="round" />
          </svg>
          <span class="cursor-label">{{ bridge.scene().cursor.label || 'NEXA' }}</span>
        </div>
      }
    </div>
  `,
  styles: `
    :host {
      display: block;
      position: fixed;
      inset: 0;
      pointer-events: none;
      z-index: 40;
      background: transparent;
    }
    .overlay-root {
      position: fixed;
      inset: 0;
      pointer-events: none;
      overflow: hidden;
    }
    .overlay-svg {
      position: absolute;
      inset: 0;
      width: 100%;
      height: 100%;
      overflow: visible;
    }
    @keyframes drawStroke {
      to { stroke-dashoffset: 0; }
    }
    .svg-draw {
      stroke-dasharray: 620;
      stroke-dashoffset: 620;
      animation: drawStroke 0.65s cubic-bezier(0.22, 1, 0.36, 1) forwards;
    }
    .skydive-note {
      position: absolute;
      box-sizing: border-box;
      width: max-content;
      max-width: min(360px, calc(100vw - 32px));
      cursor: grab;
      user-select: none;
      touch-action: none;
      display: flex;
      flex-direction: column;
      border-radius: 16px;
      padding: 12px 16px;
      font-family: 'Segoe UI', 'Inter', -apple-system, sans-serif;
      font-size: 13px;
      line-height: 1.5;
      backdrop-filter: blur(24px) saturate(170%);
      -webkit-backdrop-filter: blur(24px) saturate(170%);
      box-shadow: 0 12px 32px rgba(15, 23, 42, 0.12), 0 1px 4px rgba(15, 23, 42, 0.05);
      pointer-events: auto;
      transition: opacity 0.22s ease, transform 0.22s ease, background-color 0.2s ease, color 0.2s ease;
    }
    .skydive-note.dragging { cursor: grabbing; }
    .skydive-note.theme-light {
      background: rgba(255, 255, 255, 0.92);
      border: 1px solid rgba(0, 0, 0, 0.08);
      color: #0f172a;
    }
    .skydive-note.theme-dark {
      background: rgba(15, 23, 42, 0.9);
      border: 1px solid rgba(255, 255, 255, 0.12);
      color: #f8fafc;
    }
    .skydive-note.theme-amber {
      background: rgba(254, 243, 199, 0.94);
      border: 1px solid rgba(217, 119, 6, 0.22);
      color: #78350f;
    }
    .note-content { overflow-y: auto; min-height: 0; overscroll-behavior: contain; }
    .note-details { border: 0; background: transparent; color: inherit; cursor: pointer; text-decoration: underline; padding: 6px 0 0; }
    .skydive-note:focus-within .note-hover-controls { opacity: 1; }
    .note-body {
      margin: 0;
      font-weight: 400;
      white-space: pre-wrap;
      overflow-wrap: anywhere;
    }
    .note-hover-controls {
      opacity: 0;
      transition: opacity 0.16s ease;
    }
    .skydive-note:hover .note-hover-controls {
      opacity: 1;
    }
    .note-close {
      position: absolute;
      top: -8px;
      left: -8px;
      width: 20px;
      height: 20px;
      border-radius: 999px;
      border: 0;
      background: rgba(15, 23, 42, 0.85);
      color: #ffffff;
      font-size: 12px;
      line-height: 1;
      display: flex;
      align-items: center;
      justify-content: center;
      cursor: pointer;
    }
    .note-close:hover { background: #0f172a; }
    .note-themes {
      position: absolute;
      top: -10px;
      right: 8px;
      display: flex;
      align-items: center;
      gap: 4px;
      padding: 2px 6px;
      border-radius: 999px;
      background: rgba(255, 255, 255, 0.95);
      border: 1px solid rgba(0, 0, 0, 0.1);
      box-shadow: 0 2px 8px rgba(15, 23, 42, 0.08);
    }
    .dot {
      width: 12px;
      height: 12px;
      border-radius: 999px;
      cursor: pointer;
      padding: 0;
    }
    .note-action-btn {
      border: 0;
      background: transparent;
      color: #334155;
      font-size: 10px;
      font-weight: 500;
      line-height: 1;
      padding: 2px 5px;
      border-radius: 999px;
      cursor: pointer;
      white-space: nowrap;
    }
    .note-action-btn:hover { background: rgba(15, 23, 42, 0.08); }
    .dot.light { background: #ffffff; border: 1px solid #cbd5e1; }
    .dot.dark { background: #0f172a; border: 1px solid #334155; }
    .dot.amber { background: #fde68a; border: 1px solid #f59e0b; }
    .virtual-cursor {
      position: fixed;
      top: 0;
      left: 0;
      pointer-events: none;
      z-index: 50;
      will-change: transform;
      transition: transform 0.38s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.2s ease;
    }
    .cursor-svg {
      filter: drop-shadow(0 1px 2px rgba(15, 23, 42, 0.25));
    }
    .cursor-label {
      position: absolute;
      top: 16px;
      left: 16px;
      padding: 2px 8px;
      border-radius: 999px;
      background: rgba(15, 23, 42, 0.9);
      color: #ffffff;
      font-size: 10px;
      font-weight: 500;
      letter-spacing: 0.03em;
      white-space: nowrap;
    }
    @keyframes cyanRipple {
      0% { opacity: 0.85; transform: scale(0.35); }
      100% { opacity: 0; transform: scale(2.4); }
    }
    .cursor-ripple {
      position: absolute;
      top: -12px;
      left: -12px;
      width: 24px;
      height: 24px;
      border-radius: 999px;
      border: 2px solid #38bdf8;
      opacity: 0;
    }
    .cursor-ripple.ping {
      animation: cyanRipple 0.52s ease-out;
    }
  `,
})
export class UniversalOverlayComponent implements AfterViewInit {
  readonly bridge = inject(OverlayBridgeService);
  private readonly noteEls = viewChildren<ElementRef<HTMLElement>>('noteEl');
  private readonly destroy = inject(DestroyRef);
  private readonly lifetimes = new NoteLifetimes();
  private destroyed = false;
  private timer: ReturnType<typeof setInterval> | undefined;
  private resizeObserver?: ResizeObserver;
  readonly expanded = signal<ReadonlySet<string>>(new Set());
  readonly pinned = signal<ReadonlySet<string>>(new Set());
  readonly copiedId = signal<string | null>(null);
  private readonly sizes = signal<ReadonlyMap<string, { w: number; h: number }>>(new Map());
  private readonly orb = signal<NotePlacement['orb']>(null);
  private readonly moved = signal<NotePoint | null>(readMoved());
  readonly dragging = signal(false);
  private grab?: { dx: number; dy: number; w: number; h: number };
  private readonly viewport = signal({ w: window.innerWidth, h: window.innerHeight });
  readonly preview = (note: OverlayNote) => notePreview(note.text,note.brief);
  readonly position = (note: OverlayNote) => {
    const base = layoutNote(note, this.viewport().w, this.viewport().h,
      { size: this.sizes().get(note.id), orb: this.orb(), moved: this.moved() });
    const notes = this.bridge.scene().notes;
    const index = notes.findIndex((n) => n.id === note.id);
    if (index <= 0 || note.placement === 'anchored' || this.moved()) return base;
    const offsetY = index * 92;
    const y = Math.min(Math.max(16, base.y + offsetY), Math.max(16, this.viewport().h - 100));
    return { ...base, y, maxHeight: Math.max(0, this.viewport().h - y - 16) };
  };

  startDrag(event: PointerEvent, note: OverlayNote): void {
    const target = event.target as HTMLElement;
    // A press on the scroller itself is its scrollbar.
    if (event.button !== 0 || note.placement === 'anchored' || target.closest('button') || target.classList.contains('note-content')) return;
    const el = event.currentTarget as HTMLElement, box = el.getBoundingClientRect();
    this.grab = { dx: event.clientX - box.left, dy: event.clientY - box.top, w: box.width, h: box.height };
    el.setPointerCapture(event.pointerId);
    this.dragging.set(true);
    this.reportRegions();
  }
  drag(event: PointerEvent): void {
    if (!this.grab) return;
    this.moved.set(movedNote(event.clientX - this.grab.dx, event.clientY - this.grab.dy, this.grab, this.viewport().w, this.viewport().h));
  }
  endDrag(): void {
    if (!this.grab) return;
    this.grab = undefined;
    this.dragging.set(false);
    this.saveMoved();
  }
  resetPosition(event: Event): void {
    if ((event.target as HTMLElement).closest('button')) return;
    this.moved.set(null);
    this.saveMoved();
  }
  private saveMoved(): void {
    try {
      const at = this.moved();
      if (at) localStorage.setItem(MOVED_KEY, JSON.stringify(at));
      else localStorage.removeItem(MOVED_KEY);
    } catch { /* The position is only a preference. */ }
    requestAnimationFrame(() => this.reportRegions());
  }

  pause(note: OverlayNote): void { this.lifetimes.pause(note, Date.now()); }
  resume(note: OverlayNote): void {
    if (!this.expanded().has(note.id) && !this.pinned().has(note.id)) {
      this.lifetimes.resume(note, Date.now());
    }
  }
  togglePin(note: OverlayNote): void {
    this.pinned.update((ids) => {
      const next = new Set(ids);
      if (next.has(note.id)) {
        next.delete(note.id);
        if (!this.expanded().has(note.id)) this.lifetimes.resume(note, Date.now());
      } else {
        next.add(note.id);
        this.lifetimes.pause(note, Date.now());
      }
      return next;
    });
  }
  copyNote(note: OverlayNote): void {
    if (typeof navigator === 'undefined' || !navigator.clipboard?.writeText) return;
    void navigator.clipboard.writeText(note.text).then(() => {
      this.copiedId.set(note.id);
      setTimeout(() => {
        if (this.copiedId() === note.id) this.copiedId.set(null);
      }, 1600);
    }).catch(() => {});
  }
  toggleDetails(note: OverlayNote): void {
    this.expanded.update((ids) => {
      const next = new Set(ids);
      if (next.has(note.id)) { next.delete(note.id); this.lifetimes.resume(note, Date.now()); }
      else { next.add(note.id); this.lifetimes.pause(note, Date.now()); }
      return next;
    });
    requestAnimationFrame(() => this.reportRegions());
  }
  @HostListener('window:resize')
  onResize(): void {
    this.viewport.set({ w: window.innerWidth, h: window.innerHeight });
    requestAnimationFrame(() => this.reportRegions());
  }
  private measure(): void {
    const next = new Map(this.noteEls().map((ref) => [ref.nativeElement.dataset['id']!,
      { w: ref.nativeElement.offsetWidth, h: ref.nativeElement.offsetHeight }] as const));
    const now = this.sizes();
    if (next.size !== now.size || [...next].some(([id, s]) => now.get(id)?.w !== s.w || now.get(id)?.h !== s.h)) this.sizes.set(next);
  }
  private reportRegions(): void {
    if (this.destroyed) return;
    // While dragging, the pointer may outrun the note; the whole overlay keeps receiving it.
    if (this.dragging()) {
      this.bridge.reportInteractiveRegions([{ x: 0, y: 0, w: this.viewport().w, h: this.viewport().h }]);
      return;
    }
    const rects = this.noteEls().map((ref) => {
      const r = ref.nativeElement.getBoundingClientRect();
      return { x: Math.max(0, r.left - 12), y: Math.max(0, r.top - 14), w: r.width + 24, h: r.height + 24 };
    });
    this.bridge.reportInteractiveRegions(rects);
  }
  private expireNotes(): void {
    const scene = this.bridge.scene();
    const notes = this.lifetimes.accept(scene.notes, Date.now());
    if (notes.length !== scene.notes.length) {
      this.bridge.scene.set({ ...scene, notes });
      for (const note of scene.notes) if (!notes.includes(note)) this.bridge.dismissNote(note.id);
    }
  }


  readonly renderedShapes = computed(() =>
    this.bridge.scene().shapes.map((s: OverlayShape) => {
      const color = s.color || '#0ea5e9';
      if (s.kind === 'circle') {
        const rx = (s.w ?? 80) / 2 + 12;
        const ry = (s.h ?? 36) / 2 + 7;
        return { id: s.id, kind: 'circle' as const, path: buildCirclePath(s.x, s.y, rx, ry), color, x: s.x, y: s.y, w: s.w, h: s.h, head: '' };
      }
      if (s.kind === 'arrow') {
        const arrow = buildCurvedArrowPath(s.x, s.y, s.x2 ?? s.x + 60, s.y2 ?? s.y + 16);
        return { id: s.id, kind: 'arrow' as const, path: arrow.shaft, head: arrow.head, color, x: s.x, y: s.y, w: 0, h: 0 };
      }
      return { id: s.id, kind: 'box' as const, path: '', head: '', color, x: s.x, y: s.y, w: s.w ?? 100, h: s.h ?? 40 };
    }),
  );

  constructor() {
    effect(() => {
      const els = this.noteEls();
      this.bridge.scene();
      queueMicrotask(() => {
        if (this.destroyed) return;
        this.resizeObserver?.disconnect();
        this.resizeObserver = new ResizeObserver(() => {
          this.measure();
          requestAnimationFrame(() => this.reportRegions());
        });
        this.measure();
        for (const ref of els) this.resizeObserver.observe(ref.nativeElement);
        requestAnimationFrame(() => this.reportRegions());
      });
    });
    this.destroy.onDestroy(() => {
      this.destroyed = true;
      this.lifetimes.clear();
      if (this.timer) clearInterval(this.timer);
      this.resizeObserver?.disconnect();
      this.bridge.reportInteractiveRegions([]);
    });
  }

  ngAfterViewInit(): void {
    void this.bridge.initializeOverlayHost().then(() => this.reportRegions());
    this.timer = setInterval(() => this.expireNotes(), 250);
  }

  @HostListener('window:nexa-overlay-state', ['$event'])
  onNativeState(event: Event): void {
    const detail = (event as CustomEvent).detail;
    if (detail && typeof detail === 'object') {
      this.orb.set((window as { __nexaOrb?: NotePlacement['orb'] }).__nexaOrb ?? null);
      this.bridge.scene.set({
        shapes: Array.isArray(detail.shapes) ? detail.shapes : [],
        notes: this.lifetimes.accept(Array.isArray(detail.notes) ? detail.notes : [], Date.now()),
        cursor: detail.cursor ?? { visible: false, x: 0, y: 0, clicking: false, stale: false, label: 'NEXA' },
      });
    }
  }

  @HostListener('window:nexa-overlay-clear')
  onNativeClear(): void {
    for (const note of this.bridge.scene().notes) this.lifetimes.dismiss(note);
    this.expanded.set(new Set());
    this.grab = undefined;
    this.dragging.set(false);
    this.bridge.scene.set({
      shapes: [],
      notes: [],
      cursor: { visible: false, x: 0, y: 0, clicking: false, stale: false, label: 'NEXA' },
    });
    this.bridge.reportInteractiveRegions([]);
  }

  dismiss(id: string): void {
    const note = this.bridge.scene().notes.find((n) => n.id === id);
    if (note) this.lifetimes.dismiss(note);
    this.bridge.dismissNote(id);
  }

  setTheme(id: string, theme: NoteTheme): void {
    this.bridge.setNoteTheme(id, theme);
  }
}
