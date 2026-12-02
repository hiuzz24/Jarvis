import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';

import type { AssistantPhase } from '../../core/models/assistant-phase';
import type { ChibiAvatarState } from '../../shared/chibi-avatar';
import { NexaChibiAvatarComponent } from '../../shared/chibi-avatar';
import { JarvisIcon } from '../../shared/icon';
import type { AmbientSurfaceState } from './ambient-model';
import { ambientBadgeLabel, shouldStartAmbientDrag } from './ambient-model';

export interface AmbientStepProgress {
  readonly done: number;
  readonly total: number;
  readonly percent: number;
}

@Component({
  selector: 'nexa-ambient-shell',
  imports: [JarvisIcon, NexaChibiAvatarComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      class="ambient-stage"
      [attr.data-ambient-state]="effectiveState()"
      [attr.data-assistant-phase]="assistantPhase()"
      [attr.data-drag-enabled]="dragEnabled()"
      (mouseenter)="hoverChanged.emit(true)"
      (mouseleave)="hoverChanged.emit(false)"
      (pointerdown)="onStagePointerDown($event)"
      lang="vi">
      <nexa-chibi-avatar
        class="companion-avatar"
        [state]="avatarState()"
        [reduced]="reduced()"
        [paused]="avatarPaused()"
        [audioLevel]="audioLevel()"
        [heightPx]="146"
        data-ambient-drag-zone />

      <section
        class="companion-surface nx-glass"
        [attr.data-surface-tone]="effectiveState()"
        [attr.aria-label]="surfaceAriaLabel()"
        data-ambient-drag-zone>
        <header class="surface-head" data-ambient-drag-zone>
          <div class="head-status" data-ambient-drag-zone>
            <span class="status-dot" [attr.data-tone]="effectiveState()" aria-hidden="true"></span>
            <span class="state-label" data-ambient-drag-zone>{{ badgeLabel() }}</span>
          </div>

          <div class="head-actions" data-no-ambient-drag (mousedown)="$event.stopPropagation()">
            @switch (effectiveState()) {
              @case ('idle') {
                <button
                  type="button"
                  class="icon-btn idle-expand"
                  (click)="openWorkspace.emit()"
                  aria-label="Mở Workspace"
                  title="Mở Workspace">
                  <jarvis-icon name="expand" [size]="12" />
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeWindow.emit()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('listening') {
                <button
                  type="button"
                  class="icon-btn active-mic"
                  (click)="stopVoice.emit()"
                  aria-label="Hủy ghi âm"
                  title="Hủy ghi âm (Esc)">
                  <jarvis-icon name="mic" [size]="13" />
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeWindow.emit()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('thinking') {
                <button
                  type="button"
                  class="link-danger"
                  (click)="cancelTurn.emit()">
                  Hủy
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeWindow.emit()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('executing') {
                @if (stepProgress(); as prog) {
                  <span class="step-ratio">{{ prog.done }}/{{ prog.total }}</span>
                }
                <button
                  type="button"
                  class="link-danger"
                  (click)="cancelTurn.emit()">
                  Hủy
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeWindow.emit()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('speaking') {
                <button
                  type="button"
                  class="pill-mini-btn"
                  (click)="stopSpeech.emit()"
                  [disabled]="busyAction()">
                  Dừng nói
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeWindow.emit()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('completion') {
                <button
                  type="button"
                  class="icon-btn idle-expand"
                  (click)="openWorkspace.emit()"
                  aria-label="Mở Workspace"
                  title="Mở Workspace">
                  <jarvis-icon name="expand" [size]="12" />
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeCompleted.emit()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('waiting_approval') {
                <span class="approval-shield" aria-hidden="true">
                  <jarvis-icon name="shield" [size]="13" />
                </span>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeWindow.emit()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('cloud_consent') {
                <span class="approval-shield" aria-hidden="true">
                  <jarvis-icon name="shield" [size]="13" />
                </span>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeWindow.emit()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @default {
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeWindow.emit()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
            }
          </div>
        </header>

        <div class="surface-body" aria-live="polite" data-ambient-drag-zone>
          <ng-content />
        </div>
      </section>
    </div>
  `,
  styles: `
    :host {
      display: flex;
      align-items: flex-end;
      justify-content: center;
      width: 100%;
      max-width: 100%;
      min-width: 0;
      height: 100%;
      box-sizing: border-box;
      background: transparent;
      overflow: hidden;
    }

    .ambient-stage {
      width: 100%;
      max-width: min(440px, 100%);
      min-width: 0;
      box-sizing: border-box;
      height: 100%;
      display: flex;
      align-items: center;
      gap: var(--nx-space-1);
      padding: var(--nx-space-1) var(--nx-space-2) var(--nx-space-1) var(--nx-space-1);
      background: transparent;
    }

    .companion-avatar {
      align-self: flex-end;
      margin: 0 -4px -2px 0;
      z-index: 2;
      flex-shrink: 0;
    }

    .companion-surface {
      flex: 1 1 0;
      min-width: 0;
      min-height: 0;
      box-sizing: border-box;
      height: auto;
      max-height: 100%;
      overflow: hidden;
      align-self: center;
      border-radius: var(--nx-radius-lg);
      padding: 6px var(--nx-space-3);
      display: flex;
      flex-direction: column;
      gap: var(--nx-space-1);
      border: 1px solid var(--nx-border);
      /* Solid opaque token surface ensures crisp readability over bright, dark, or noisy wallpapers. */
      background-color: var(--nx-bg-raised);
      background-image: radial-gradient(circle at 14% 0%, var(--nx-accent-subtle), transparent 62%);
      color: var(--nx-text);
      box-shadow: var(--nx-shadow-ambient);
    }

    .companion-surface[data-surface-tone='listening'],
    .companion-surface[data-surface-tone='speaking'] {
      border-color: var(--nx-border-focus);
    }

    .companion-surface[data-surface-tone='waiting_approval'],
    .companion-surface[data-surface-tone='cloud_consent'],
    .companion-surface[data-surface-tone='partial'] {
      border-color: var(--nx-warn);
    }

    .companion-surface[data-surface-tone='completion'] {
      border-color: var(--nx-ok);
    }

    .companion-surface[data-surface-tone='error'] {
      border-color: var(--nx-danger);
    }

    .surface-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--nx-space-2);
    }

    .head-status {
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-2);
      min-width: 0;
    }

    .status-dot {
      width: 7px;
      height: 7px;
      border-radius: 9999px;
      background: var(--nx-muted);
      flex-shrink: 0;
    }

    .status-dot[data-tone='idle'],
    .status-dot[data-tone='completion'] {
      background: var(--nx-ok);
    }

    .status-dot[data-tone='listening'],
    .status-dot[data-tone='speaking'] {
      background: var(--nx-accent);
    }

    .status-dot[data-tone='waiting_approval'],
    .status-dot[data-tone='cloud_consent'],
    .status-dot[data-tone='partial'],
    .status-dot[data-tone='offline'] {
      background: var(--nx-warn);
    }

    .status-dot[data-tone='thinking'],
    .status-dot[data-tone='executing'] {
      background: var(--nx-info);
    }

    .status-dot[data-tone='error'] {
      background: var(--nx-danger);
    }

    .state-label {
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-xs);
      font-weight: 600;
      letter-spacing: 0.05em;
      text-transform: uppercase;
      color: var(--nx-text-strong);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .head-actions {
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-1);
      flex-shrink: 0;
    }

    .icon-btn {
      width: 24px;
      height: 24px;
      display: inline-grid;
      place-items: center;
      border: 1px solid var(--nx-border-subtle);
      border-radius: 9999px;
      background: var(--nx-control-bg);
      color: var(--nx-muted);
      cursor: pointer;
      transition: background var(--nx-dur-2) var(--nx-ease), color var(--nx-dur-2) var(--nx-ease);
    }

    .icon-btn:hover {
      background: var(--nx-control-hover);
      color: var(--nx-text-strong);
    }

    .icon-btn jarvis-icon {
      pointer-events: none;
    }

    .icon-btn:focus-visible,
    .pill-mini-btn:focus-visible,
    .link-danger:focus-visible {
      outline: var(--nx-focus);
      outline-offset: 2px;
    }

    .icon-btn.active-mic {
      border-color: var(--nx-border-focus);
      background: var(--nx-accent-subtle);
      color: var(--nx-text-strong);
    }

    .step-ratio {
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .approval-shield {
      color: var(--nx-warn);
      display: inline-grid;
      place-items: center;
    }

    .pill-mini-btn {
      border: 1px solid var(--nx-border);
      border-radius: var(--nx-radius-sm);
      padding: 2px var(--nx-space-2);
      background: var(--nx-accent-subtle);
      color: var(--nx-text-strong);
      font-size: var(--nx-text-xs);
      font-weight: 500;
      white-space: nowrap;
      flex-shrink: 0;
      cursor: pointer;
    }

    .pill-mini-btn:hover:not(:disabled) {
      background: var(--nx-control-hover);
    }

    .link-danger {
      border: 0;
      border-radius: var(--nx-radius-sm);
      background: transparent;
      padding: 2px var(--nx-space-1);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
      white-space: nowrap;
      cursor: pointer;
    }

    .link-danger:hover {
      color: var(--nx-danger);
    }

    .surface-body {
      display: flex;
      flex-direction: column;
      gap: var(--nx-space-1);
      min-width: 0;
    }

    .ambient-stage[data-drag-enabled='true'] [data-ambient-drag-zone] {
      cursor: grab;
      user-select: none;
      -webkit-user-select: none;
    }

    .ambient-stage[data-drag-enabled='true'] [data-ambient-drag-zone]:active {
      cursor: grabbing;
    }

    .ambient-stage [data-no-ambient-drag],
    .ambient-stage [data-no-ambient-drag] *,
    .ambient-stage button,
    .ambient-stage textarea,
    .ambient-stage input {
      cursor: auto;
      user-select: auto;
      -webkit-user-select: auto;
    }

    .ambient-stage button {
      cursor: pointer;
    }

    @media (forced-colors: active) {
      .companion-surface {
        background-color: Canvas;
        background-image: none;
        border-color: CanvasText;
        color: CanvasText;
      }

      .icon-btn,
      .pill-mini-btn {
        border-color: ButtonBorder;
        background: ButtonFace;
        color: ButtonText;
      }
    }
  `,
})
export class AmbientShellComponent {
  readonly effectiveState = input.required<AmbientSurfaceState>();
  readonly assistantPhase = input.required<AssistantPhase>();
  readonly avatarState = input.required<ChibiAvatarState>();
  readonly avatarPaused = input<boolean>(false);
  readonly reduced = input<boolean>(false);
  readonly audioLevel = input<number | null>(null);
  readonly serverConnected = input<boolean>(true);
  readonly busyAction = input<boolean>(false);
  readonly stepProgress = input<AmbientStepProgress | null>(null);
  readonly dragEnabled = input<boolean>(false);

  readonly hoverChanged = output<boolean>();
  readonly startVoice = output<void>();
  readonly stopVoice = output<void>();
  readonly cancelTurn = output<void>();
  readonly stopSpeech = output<void>();
  readonly openWorkspace = output<void>();
  readonly closeWindow = output<void>();
  readonly closeCompleted = output<void>();
  readonly startDrag = output<void>();

  readonly badgeLabel = computed(() =>
    ambientBadgeLabel(this.effectiveState(), this.serverConnected()),
  );

  readonly surfaceAriaLabel = computed(() => `NEXA Ambient — ${this.badgeLabel()}`);

  onStagePointerDown(event: PointerEvent): void {
    const rawTarget = event.target as Node | null;
    const target =
      rawTarget instanceof Element ? rawTarget : (rawTarget?.parentElement ?? null);
    const inDragZone = target?.closest('[data-ambient-drag-zone]') !== null;
    const inInteractiveControl =
      target?.closest(
        '[data-no-ambient-drag], button, textarea, input, select, a, [role="button"], [contenteditable="true"]',
      ) !== null;
    const hasTextSelection =
      typeof window !== 'undefined' && (window.getSelection()?.toString().trim().length ?? 0) > 0;
    if (
      shouldStartAmbientDrag({
        supported: this.dragEnabled(),
        defaultPrevented: event.defaultPrevented,
        button: event.button,
        buttons: event.buttons,
        pointerType: event.pointerType,
        isPrimary: event.isPrimary,
        inDragZone,
        inInteractiveControl,
        hasTextSelection,
      })
    ) {
      event.preventDefault();
      this.startDrag.emit();
    }
  }
}
