import { NgTemplateOutlet } from '@angular/common';
import {
  afterNextRender,
  Injector,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  HostListener,
  inject,
  OnDestroy,
  OnInit,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize } from 'rxjs';
import {
  computeDockSnap,
  formatCleanNoteText,
  fullNoteText,
  humanizeApprovalSummary,
  isDoubleEscape,
  needsFirstTimeCloudConsent,
  OrbVisualMode,
} from '../../core/skydive/skydive-model';
import {
  completionShownAsDone,
  isSupportedProjection,
  orbModeFromProjection,
  pauseAction,
  windowChoiceTurn,
  type WindowChoice,
  shouldDisplayTurnNote,
  captionFades,
  whisperCaptionFromState,
} from '../../core/skydive/skydive-projection';
import { activatesStop, StopCoordinatorModel, StopSource } from '../../core/skydive/stop-controller';
import { buildApprovalQueue, pendingApprovalId, describeApprovalIntent, approvalVisibleArguments } from '../../core/chat/approval-dock-model';
import { ChatService, providerForModel } from '../../core/services/chat-service';
import { CloudConsentService } from '../../core/services/cloud-consent-service';
import { DeviceFeed } from '../../core/services/device-feed';
import { turnError } from '../../core/models/turn-error';
import { OverlayBridgeService } from '../../core/services/overlay-bridge';
import { SpeechService } from '../../core/services/speech-service';
import { ToolService } from '../../core/services/tool-service';
import { VoiceSessionService } from '../../core/services/voice-session-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { NexaOrbCanvasComponent } from './nexa-orb-canvas';
import { SkydiveApprovalCardComponent } from './skydive-approval-card';
import { UniversalOverlayComponent } from './universal-overlay';

/**
 * Primary Skydive Pure Orb Control Dock.
 * Default state: ONLY the 48×48px glossy black NEXA orb at Top-Center (top: 14px).
 * Zero chat panels, zero history drawers, zero 36-page settings hierarchy.
 */
@Component({
  selector: 'nexa-skydive-dock',
  imports: [
    NgTemplateOutlet,
    NexaOrbCanvasComponent,
    SkydiveApprovalCardComponent,
    UniversalOverlayComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      class="dock-anchor"
      [class]="'dock-anchor snap-' + state.dockPosition() + (dockHidden() ? ' dock-hidden' : '') + (isDragging() ? ' dragging' : '')"
      [style.left.px]="dragX()">

      <div
        class="skydive-stage"
        [class.is-orb-mode]="!textMode()"
        [class.controls-open]="hoverControlsOpen() || working() || !!pauseAction() || !!windowChoiceTurn()"
        (mouseenter)="onStageEnter()"
        (mouseleave)="onStageLeave()">
        <div
          class="skydive-pill"
          [class.mode-text]="textMode()"
          (pointerdown)="onPillPointerDown($event)"
          (pointermove)="onPillPointerMove($event)"
          (pointerup)="onPillPointerUp($event)"
          (pointercancel)="onPillPointerCancel($event)">

          <button
            type="button"
            class="orb-trigger-btn"
            draggable="false"
            (contextmenu)="$event.preventDefault()"
            (dragstart)="$event.preventDefault()"
            title="Bấm để gõ lệnh (Ctrl + D) · Kéo để đổi vị trí"
            [attr.aria-label]="'NEXA · ' + orbMode()"
            (click)="onOrbClick($event)">
            <nexa-orb-canvas
              [mode]="orbMode()"
              [size]="textMode() ? 34 : 46"
              [showAura]="!textMode()"
              [gazeX]="gazeX()"
              [gazeY]="gazeY()"
              [audioLevel]="state.audioLevel()"
              [completed]="isCompletedVerified()" />
          </button>

          @if (textMode()) {
            <input
              #commandInput
              type="text"
              class="command-input"
              [value]="draft()"
              (input)="draft.set($any($event.target).value)"
              (keydown)="onInputKeyDown($event)"
              (blur)="onInputBlur()"
              [placeholder]="working() ? 'Bổ sung hoặc đổi yêu cầu…' : 'Nhập lệnh cho NEXA rồi nhấn Enter…'"
              autocomplete="off"
              spellcheck="false" />

            @if (working() || pauseAction() || windowChoiceTurn()) {
              <ng-container [ngTemplateOutlet]="pauseButton" />
              <ng-container [ngTemplateOutlet]="stopButton" />
            }
            <button
              type="button"
              class="mic-btn"
              title="Quay về chế độ Điều khiển / Giọng nói (Ctrl + D)"
              aria-label="Thu gọn về quả cầu"
              (click)="setTextMode(false, $event)">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z" />
                <path d="M19 10v2a7 7 0 0 1-14 0v-2" />
                <line x1="12" x2="12" y1="19" y2="22" />
              </svg>
            </button>
          }
        </div>

        @if (!textMode()) {
          <div class="orb-hover-controls" (mouseenter)="onStageEnter()" (mouseleave)="onStageLeave()">
            <ng-container [ngTemplateOutlet]="stopButton" />
            <ng-container [ngTemplateOutlet]="pauseButton" />
            <button
              type="button"
              class="micro-glass-btn type-btn"
              title="Gõ lệnh (Ctrl + D)"
              aria-label="Mở thanh gõ lệnh"
              (click)="setTextMode(true, $event)">
              <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <rect x="2" y="4" width="20" height="16" rx="2" />
                <path d="M6 8h.01M10 8h.01M14 8h.01M18 8h.01M8 12h.01M12 12h.01M16 12h.01M7 16h10" />
              </svg>
            </button>
          </div>
        }
      </div>

      @if (!activeApproval() && !resumeConsent() && !showOneTimeConsent() && !windowChoiceTurn() && shownCaption(); as caption) {
        <div class="whisper-caption" role="status" aria-live="polite">{{ caption }}</div>
      }

      @if (activeApproval(); as req) {
        <nexa-skydive-approval-card
          [summary]="approvalIntent(req)"
          [toolCode]="req.toolCode"
          [argumentText]="approvalArguments(req.arguments)"
          [busy]="deciding()"
          (approve)="decideApproval(req.id, true)"
          (deny)="decideApproval(req.id, false)" />
      } @else if (resumeConsent()) {
        <nexa-skydive-approval-card
          summary="Cho phép gửi lệnh và tiến độ tới DeepSeek để tiếp tục lần này?"
          approveLabel="Cho phép lần này"
          denyLabel="Để sau"
          (approve)="confirmResume()"
          (deny)="resumeConsent.set(null)" />
      } @else if (showOneTimeConsent()) {
        <nexa-skydive-approval-card
          summary="Cho phép gửi yêu cầu tới trợ lý AI đám mây trong lần thiết lập này?"
          approveLabel="Đồng ý (Enter)"
          denyLabel="Để sau (Esc)"
          (approve)="acceptFirstTimeConsent()"
          (deny)="dismissFirstTimeConsent()" />
      } @else if (windowChoiceTurn(); as id) {
        @for (question of [id]; track question) {
          <nexa-skydive-approval-card
            summary="Việc này cần cửa sổ khác. Bạn muốn tiếp tục thế nào?"
            policyText="Lựa chọn chỉ áp dụng cho việc này. Các quyền khác giữ nguyên."
            approveLabel="Cho mở cửa sổ khác"
            denyLabel="Giữ cửa sổ này"
            [busy]="controlBusy() || sending()"
            (approve)="chooseWindow(question, 'ALLOW')"
            (deny)="chooseWindow(question, 'KEEP')" />
        }
      }
    </div>

    <ng-template #pauseButton>
      @if (pauseAction(); as action) {
        <button
          type="button"
          class="micro-glass-btn pause-btn"
          [class.resume-btn]="action === 'resume'"
          [disabled]="controlBusy() || sending() || !!resumeConsent()"
          [attr.title]="action === 'pause' ? 'Tạm dừng' : 'Tiếp tục'"
          [attr.aria-label]="action === 'pause' ? 'Tạm dừng' : 'Tiếp tục'"
          (pointerdown)="onPauseAction($event)"
          (mousedown)="$event.preventDefault()"
          (click)="onPauseAction($event)">
          <svg width="13" height="13" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">
            @if (action === 'pause') {
              <rect x="3" y="2" width="3.5" height="12" rx="1" />
              <rect x="9.5" y="2" width="3.5" height="12" rx="1" />
            } @else {
              <path d="M4 2.5a.8.8 0 0 1 1.2-.7l9 5.5a.8.8 0 0 1 0 1.4l-9 5.5a.8.8 0 0 1-1.2-.7z" />
            }
          </svg>
        </button>
      }
    </ng-template>

    <!-- Stop keeps page focus where it is on mousedown: a focus change ends the SDK's typing before Stop arrives. -->
    <ng-template #stopButton>
      <button
        type="button"
        class="micro-glass-btn stop-btn"
        title="Dừng khẩn cấp (Esc × 2)"
        aria-label="Dừng khẩn cấp"
        (pointerdown)="onStopActivation($event)"
        (mousedown)="$event.preventDefault()"
        (click)="onStopActivation($event)">
        <svg width="10" height="10" viewBox="0 0 24 24" fill="currentColor">
          <rect x="4" y="4" width="16" height="16" rx="3" />
        </svg>
      </button>
    </ng-template>

    <!-- Isolated non-native preview overlay only (no fake browser tray). -->
    @if (!state.isDesktopShell()) {
      <nexa-universal-overlay />
    }
  `,
  styles: `
    :host {
      display: block;
      position: fixed;
      inset: 0;
      background: transparent;
      pointer-events: none;
      font-family: 'Segoe UI', 'Inter', -apple-system, sans-serif;
    }
    .dock-anchor {
      position: fixed;
      top: 14px;
      z-index: 50;
      display: flex;
      flex-direction: column;
      gap: 10px;
      pointer-events: auto;
      transition: left 0.34s cubic-bezier(0.22, 1, 0.36, 1), transform 0.34s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.2s ease;
    }
    .dock-anchor.snap-left {
      left: 16px;
      transform: translateX(0);
      align-items: flex-start;
    }
    .dock-anchor.snap-center {
      left: 50%;
      transform: translateX(-50%);
      align-items: center;
    }
    .dock-anchor.snap-right {
      left: calc(100vw - 16px);
      transform: translateX(-100%);
      align-items: flex-end;
    }
    .dock-anchor.dragging {
      transition: none;
      transform: translateX(-50%);
    }
    .dock-anchor.dock-hidden {
      opacity: 0;
      pointer-events: none;
      transform: translate(-50%, -22px) scale(0.85);
    }
    .skydive-stage {
      position: relative;
      display: flex;
      align-items: center;
      justify-content: center;
    }
    .skydive-pill {
      height: 48px;
      width: 48px;
      border-radius: 999px;
      background: transparent;
      border: 1px solid transparent;
      box-shadow: 0 10px 28px rgba(15, 23, 42, 0.22);
      display: flex;
      align-items: center;
      justify-content: center;
      gap: 10px;
      cursor: grab;
      transition:
        width 0.32s cubic-bezier(0.22, 1, 0.36, 1),
        height 0.32s cubic-bezier(0.22, 1, 0.36, 1),
        background-color 0.26s ease,
        border-color 0.26s ease,
        box-shadow 0.26s ease,
        padding 0.28s ease;
    }
    .skydive-pill:active { cursor: grabbing; }
    .skydive-pill.mode-text {
      height: 46px;
      width: min(400px, 90vw);
      padding-left: 6px;
      padding-right: 8px;
      background: rgba(255, 255, 255, 0.84);
      backdrop-filter: blur(24px) saturate(180%);
      -webkit-backdrop-filter: blur(24px) saturate(180%);
      border: 1px solid rgba(0, 0, 0, 0.08);
      box-shadow: 0 10px 32px rgba(15, 23, 42, 0.12), 0 1px 0 rgba(255, 255, 255, 0.9) inset;
    }
    .orb-trigger-btn {
      border: 0;
      padding: 0;
      background: transparent;
      border-radius: 999px;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      cursor: pointer;
      flex: none;
      outline: none;
    }
    .command-input {
      flex: 1;
      min-width: 0;
      border: 0;
      outline: none;
      background: transparent;
      font-size: 13.5px;
      color: #0f172a;
      cursor: text;
    }
    .command-input::placeholder { color: #94a3b8; }
    .mic-btn {
      width: 28px;
      height: 28px;
      border: 0;
      border-radius: 999px;
      background: transparent;
      color: #64748b;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      cursor: pointer;
      flex: none;
      transition: background-color 0.16s ease, color 0.16s ease;
    }
    .mic-btn:hover { background: rgba(14, 165, 233, 0.12); color: #0284c7; }
    .orb-hover-controls {
      position: absolute;
      left: calc(100% + 8px);
      top: 50%;
      transform: translateY(-50%) translateX(-4px);
      display: flex;
      align-items: center;
      gap: 6px;
      opacity: 0;
      pointer-events: none;
      transition: opacity 0.18s ease, transform 0.18s ease;
    }
    .dock-anchor.snap-right .orb-hover-controls {
      left: auto;
      right: calc(100% + 8px);
      transform: translateY(-50%) translateX(4px);
    }
    /* Anchor Stop beside the Orb. The pause/play icon takes the same slot in either state. */
    .dock-anchor.snap-right .orb-hover-controls .pause-btn { order: -1; }
    .pause-btn { color: #334155; }
    .resume-btn { color: #036453; }
    .pause-btn:disabled { cursor: wait; opacity: .56; }
    .micro-glass-btn:focus-visible { outline: 2px solid #0369a1; outline-offset: 2px; }
    .dock-anchor.snap-center .type-btn {
      position: absolute;
      right: calc(100% + 64px);
    }
    .orb-hover-controls::before {
      content: '';
      position: absolute;
      left: -14px;
      right: -14px;
      top: -10px;
      bottom: -10px;
      z-index: -1;
    }
    .skydive-stage.is-orb-mode:hover .orb-hover-controls,
    .skydive-stage.is-orb-mode.controls-open .orb-hover-controls {
      opacity: 1;
      pointer-events: auto;
      transform: translateY(-50%) translateX(0);
    }
    .whisper-caption {
      width: max-content;
      max-width: 240px;
      padding: 2px 9px;
      border-radius: 10px;
      background: rgba(15, 23, 42, 0.78);
      color: #f8fafc;
      font-size: 11.5px;
      line-height: 1.35;
      text-align: center;
      text-wrap: balance;
      pointer-events: none;
    }
    .micro-glass-btn {
      width: 28px;
      height: 28px;
      border-radius: 999px;
      background: rgba(255, 255, 255, 0.88);
      backdrop-filter: blur(20px);
      -webkit-backdrop-filter: blur(20px);
      border: 1px solid rgba(0, 0, 0, 0.08);
      box-shadow: 0 6px 18px rgba(15, 23, 42, 0.12);
      display: flex;
      align-items: center;
      justify-content: center;
      cursor: pointer;
      transition: transform 0.15s ease, background-color 0.15s ease;
    }
    .micro-glass-btn:hover { background: rgba(255, 255, 255, 0.98); transform: scale(1.06); }
    .stop-btn { color: #f43f5e; }
    .type-btn { color: #475569; }
    .browser-tray-trigger {
      position: fixed;
      right: 14px;
      bottom: 14px;
      width: 34px;
      height: 34px;
      border-radius: 10px;
      border: 1px solid rgba(0, 0, 0, 0.08);
      background: rgba(255, 255, 255, 0.85);
      display: flex;
      align-items: center;
      justify-content: center;
      cursor: pointer;
      pointer-events: auto;
      box-shadow: 0 4px 12px rgba(15, 23, 42, 0.1);
    }
    .browser-tray-popover {
      position: fixed;
      right: 14px;
      bottom: 56px;
      pointer-events: auto;
      z-index: 60;
    }
  `,
})
export class SkydiveDockComponent implements OnInit, OnDestroy {
  readonly state = inject(WorkspaceState);
  private readonly feed = inject(DeviceFeed);
  private readonly chat = inject(ChatService);
  private readonly speech = inject(SpeechService);
  private readonly tools = inject(ToolService);
  private readonly voice = inject(VoiceSessionService);
  private readonly cloudConsents = inject(CloudConsentService);
  private readonly overlay = inject(OverlayBridgeService);
  private readonly renderInjector = inject(Injector);
  private readonly destroy = inject(DestroyRef);

  private readonly commandInput = viewChild<ElementRef<HTMLInputElement>>('commandInput');
  private readonly stopModel = new StopCoordinatorModel();
  private readonly sessionHistory: string[] = [];
  private hoverCloseTimer?: ReturnType<typeof setTimeout>;

  readonly textMode = signal(false);
  readonly dockHidden = signal(false);
  readonly hoverControlsOpen = signal(false);
  readonly draft = signal('');
  readonly sending = signal(false);
  readonly deciding = signal(false);
  readonly stopStatusMessage = signal('');
  readonly controlBusy = signal(false);
  readonly resumeConsent = signal<{ turnId: string; deviceId: string; epoch: number; choice?: WindowChoice } | null>(null);
  readonly windowChoiceTurn = computed(() => {
    const id = this.state.latestTurn()?.id ?? null;
    if (!id || !this.state.selectedDeviceId()) return null;
    return windowChoiceTurn(this.state.coordinatorProjection(), id, this.state.activeConversationId(),
      this.feed.connected(), !!this.stopStatusMessage() || this.stopModel.wasTurnCancelled(id));
  });
  private resumePress: string | null = null;
  readonly pauseAction = computed(() => {
    const current = this.state.coordinatorProjection();
    const id = this.state.latestTurn()?.id ?? null;
    if (!id || !this.state.selectedDeviceId() || current?.conversationId !== this.state.activeConversationId()) return null;
    return pauseAction(current, id, this.feed.connected(), !!this.stopStatusMessage() || this.stopModel.wasTurnCancelled(id));
  });
  readonly isDragging = signal(false);
  readonly dragX = signal<number | null>(null);
  readonly gazeX = signal(0);
  readonly gazeY = signal(0);

  private readonly locallyDecidedIds = signal<ReadonlySet<string>>(new Set());
  private readonly stoppedApprovalIds = signal<ReadonlySet<string>>(new Set());
  private readonly consentDismissedOnce = signal(false);
  private pendingConsentCommand: string | null = null;
  private dragStartX = 0;
  private dragStartY = 0;
  private dragPointerId: number | null = null;
  private dragCaptureHost: HTMLElement | null = null;
  private readonly dragSettledRevision = signal(0);
  private didDrag = false;
  private lastEscMs: number | null = null;
  private lastReplyShownId = '';
  private hasHydratedTurns = false;
  private initialHydratedTurnId: string | null = null;

  readonly pendingApprovals = computed(() =>
    buildApprovalQueue(this.feed.toolHistory().filter(req => req.deviceId === this.state.selectedDeviceId()), new Set([...this.locallyDecidedIds(), ...this.stoppedApprovalIds()])),
  );
  readonly activeApproval = computed(() => this.pendingApprovals()[0] ?? null);

  readonly showOneTimeConsent = computed(() => {
    if (this.pendingConsentCommand === null) return false;
    const provider = providerForModel(this.state.selectedModel());
    return needsFirstTimeCloudConsent(this.cloudConsents.values(), provider, this.consentDismissedOnce());
  });

  readonly isCompletedVerified = computed(() => completionShownAsDone(this.state.coordinatorProjection()));

  readonly orbMode = computed<OrbVisualMode>(() => {
    if (this.activeApproval() || this.showOneTimeConsent() || this.windowChoiceTurn()) return 'approval';
    if (this.sending()) return 'executing';
    const proj = this.state.coordinatorProjection();
    if (isSupportedProjection(proj)) {
      return orbModeFromProjection(proj, false, this.textMode());
    }
    if (this.state.chatThinking() || this.state.activeRunningTool()) return 'executing';
    if (this.textMode()) return 'idle';
    return 'listening';
  });

  readonly whisperCaption = computed(() =>
    whisperCaptionFromState(
      this.state.coordinatorProjection(),
      this.feed.connected(),
      this.stopStatusMessage(),
    ),
  );

  readonly working = computed(() => this.orbMode() === 'executing' || this.orbMode() === 'approval');

  private readonly captionFades = computed(() => captionFades(
    this.state.coordinatorProjection(),
    this.feed.connected(),
    !!this.stopStatusMessage() && this.stopModel.snapshot().status !== 'stopped_acked',
  ));
  private readonly fadedCaption = signal('');
  readonly shownCaption = computed(() => {
    const caption = this.whisperCaption();
    return caption === this.fadedCaption() ? '' : caption;
  });

  constructor() {
    // A finished caption goes away; the window it needs would keep covering the app below.
    effect((onCleanup) => {
      const caption = this.whisperCaption();
      this.fadedCaption.set('');
      if (!caption || !this.captionFades()) return;
      const timer = setTimeout(() => this.fadedCaption.set(caption), 8000);
      onCleanup(() => clearTimeout(timer));
    });

    effect(() => {
      const pending = this.resumeConsent();
      if (pending && ((pending.choice ? this.windowChoiceTurn() !== pending.turnId : this.pauseAction() !== 'resume') ||
          this.state.selectedDeviceId() !== pending.deviceId ||
          this.state.coordinatorProjection()?.runId !== pending.turnId)) this.resumeConsent.set(null);
    });

    // Refresh Coordinator projection on every chat update / reconnect.
    effect(() => {
      this.feed.chatChange();
      this.feed.connected();
      if (this.state.owner()) this.state.refreshProjection();
    });

    // Sync ONLY current-session non-spoken replies to the Universal Screen Overlay.
    effect(() => {
      const turn = this.state.latestTurn();
      if (!this.hasHydratedTurns && this.state.turns().length > 0) {
        this.hasHydratedTurns = true;
        this.initialHydratedTurnId = turn?.id ?? null;
        return;
      }
      if (!this.hasHydratedTurns || !shouldDisplayTurnNote(turn?.id, this.initialHydratedTurnId, this.hasHydratedTurns)) {
        return;
      }
      if (!turn || this.stopModel.wasTurnCancelled(turn.id) || !['SUCCEEDED', 'WAITING_TOOL', 'FAILED'].includes(turn.status)) return;
      const replyKey = [turn.id, turn.status, turn.reply, turn.briefReply, turn.toolResult].join(':');
      if (replyKey === this.lastReplyShownId) return;
      const speechActive = this.state.activeSpeechJob()?.status === 'SPEAKING';
      if (speechActive) return;
      const clean = fullNoteText(turn.reply || turn.toolResult || (turn.status === 'FAILED' ? turnError(turn.errorCode) : ''));
      if (!clean) return;
      this.lastReplyShownId = replyKey;
      this.overlay.showAnswerNote(clean,undefined,turn.briefReply ?? undefined);
    });

    // Resize native Tauri window smoothly only when authenticated (never squeeze login window).
    effect(() => {
      if (!this.state.isDesktopShell() || !this.state.owner()) return;
      this.dragSettledRevision();
      const text = this.textMode();
      const hasCard = !!this.activeApproval() || !!this.resumeConsent() || this.showOneTimeConsent() || !!this.windowChoiceTurn();
      const caption = this.shownCaption();
      const w = hasCard || text ? 420 : caption ? 264 : this.pauseAction() ? 204 :
        this.state.dockPosition() === 'center' ? 128 : 144;
      const h = hasCard ? 320 : caption.length > 38 ? 110 : caption ? 94 : 72; // over 38 characters wraps to a second line
      this.state.resizeDockWindow(w, h, this.state.dockPosition());
    });
  }

  ngOnInit(): void {
    this.state.initSession(this.destroy);
    this.feed.connect();
    this.cloudConsents.refresh();
  }

  ngOnDestroy(): void {
    this.feed.disconnect();
  }

  setTextMode(enable: boolean, event?: Event): void {
    event?.stopPropagation();
    if (this.dockHidden()) this.dockHidden.set(false);
    this.textMode.set(enable);
    if (enable) {
      afterNextRender(() => this.commandInput()?.nativeElement.focus(), { injector: this.renderInjector });
    }
  }

  onOrbClick(event: MouseEvent): void {
    event.stopPropagation();
    if (this.didDrag) {
      this.didDrag = false;
      return;
    }
    this.setTextMode(!this.textMode());
  }

  onStageEnter(): void {
    clearTimeout(this.hoverCloseTimer);
    this.hoverControlsOpen.set(true);
  }

  onStageLeave(): void {
    clearTimeout(this.hoverCloseTimer);
    this.hoverCloseTimer = setTimeout(() => this.hoverControlsOpen.set(false), 140);
  }

  onInputBlur(): void {
    if (this.dragPointerId !== null) return;
    if (!this.draft().trim()) {
      this.setTextMode(false);
    }
  }

  onInputKeyDown(event: KeyboardEvent): void {
    if (event.isComposing || event.keyCode === 229) return;
    if (event.key === 'ArrowUp' && !this.draft() && this.sessionHistory.length > 0) {
      event.preventDefault();
      this.draft.set(this.sessionHistory[this.sessionHistory.length - 1]);
      return;
    }
    if (event.key === 'Escape') {
      event.preventDefault();
      this.setTextMode(false);
      return;
    }
    if (event.key === 'Enter' && this.draft().trim()) {
      event.preventDefault();
      const text = this.draft().trim();
      this.resumeConsent.set(null);
      this.sessionHistory.push(text);
      if (this.sessionHistory.length > 10) this.sessionHistory.shift();
      this.draft.set('');
      this.setTextMode(false);
      this.sendCommand(text);
    }
  }

  private sendCommand(content: string): void {
    const model = this.state.selectedModel();
    const provider = providerForModel(model);
    if (needsFirstTimeCloudConsent(this.cloudConsents.values(), provider, this.consentDismissedOnce())) {
      this.pendingConsentCommand = content;
      return;
    }
    this.dispatchCommand(content, this.cloudConsents.always(provider));
  }

  private dispatchCommand(content: string, cloudConsent: boolean): void {
    const model = this.state.selectedModel();
    const provider = providerForModel(model);
    const sendEpoch = this.stopModel.beginSend();
    this.stopStatusMessage.set('');
    this.hasHydratedTurns = true;
    this.sending.set(true);
    const sendToConv = (convId: string) => {
      this.chat
        .send(
          convId,
          {
            content,
            provider,
            model,
            deviceId: this.state.selectedDeviceId() || null,
            cloudConsent,
            executionMode: this.state.executionMode(),
          },
          crypto.randomUUID(),
        )
        .pipe(
          takeUntilDestroyed(this.destroy),
          finalize(() => this.sending.set(false)),
        )
        .subscribe({
          next: turn => this.cancelIfStoppedWhileSending(sendEpoch, turn.id),
          error: () => {
            if (!this.stopModel.shouldCancelLateTurn(sendEpoch)) {
              this.overlay.showAnswerNote('Chưa thể thực hiện yêu cầu lúc này.');
            }
          },
        });
    };

    const existingConv = this.state.activeConversationId();
    if (existingConv) {
      sendToConv(existingConv);
      return;
    }
    this.chat
      .create(content.slice(0, 48))
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: (conv) => {
          this.state.setActiveConversation(conv.id);
          if (this.stopModel.shouldCancelLateTurn(sendEpoch)) {
            this.sending.set(false);
            return;
          }
          sendToConv(conv.id);
        },
        error: () => this.sending.set(false),
      });
  }

  acceptFirstTimeConsent(): void {
    const pending = this.pendingConsentCommand;
    this.pendingConsentCommand = null;
    this.consentDismissedOnce.set(true);
    const provider = providerForModel(this.state.selectedModel());
    const existing = this.cloudConsents.values().find((c) => c.provider === provider);
    if (existing) {
      this.cloudConsents.update(existing, 'ALWAYS').subscribe({
        next: () => this.cloudConsents.refresh(),
        error: () => {},
      });
    }
    if (pending) this.dispatchCommand(pending, true);
  }

  dismissFirstTimeConsent(): void {
    this.pendingConsentCommand = null;
    this.consentDismissedOnce.set(true);
  }

  readonly approvalIntent = describeApprovalIntent;
  readonly approvalArguments = approvalVisibleArguments;

  approvalSummary(toolCode: string, args?: Record<string, unknown> | null): string {
    return humanizeApprovalSummary(toolCode, args);
  }

  decideApproval(id: string, allow: boolean): void {
    if (this.deciding()) return;
    const approvalId = pendingApprovalId(this.pendingApprovals().find((request) => request.id === id));
    if (!approvalId) { this.stopStatusMessage.set('Yêu cầu không còn chờ duyệt. Đang cập nhật trạng thái.'); this.state.refreshProjection(); return; }
    this.deciding.set(true);
    this.tools
      .decide(approvalId, allow)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.deciding.set(false)),
      )
      .subscribe({
        next: () => {
          this.locallyDecidedIds.update((prev) => new Set([...prev, id]));
          this.stopStatusMessage.set(allow ? 'Đã duyệt. Đang chờ kết quả thực thi.' : 'Đã từ chối thao tác.');
          this.state.refreshProjection();
        },
        error: () => {
          this.stopStatusMessage.set('Chưa xác nhận được quyết định. Yêu cầu vẫn được giữ để kiểm tra lại.');
          this.state.refreshProjection();
        },
      });
  }

  onPauseAction(event: MouseEvent): void {
    event.stopPropagation();
    const action = this.pauseAction();
    const id = this.state.coordinatorProjection()?.runId;
    const deviceId = this.state.selectedDeviceId();
    if (!id || !deviceId || !action || this.controlBusy() || this.sending() || this.resumeConsent()) return;
    if (event.type === 'pointerdown') {
      this.resumePress = null;
      if (!activatesStop(event)) return;
      if (action === 'resume') { this.resumePress = id; return; }
    } else if (event.detail !== 0) {
      // The click completing a Pause press must never continue a task that just became paused.
      const held = this.resumePress;
      this.resumePress = null;
      if (action !== 'resume' || held !== id) return;
    }
    if (action === 'pause') {
      this.controlBusy.set(true);
      this.chat.pause(id, deviceId).pipe(takeUntilDestroyed(this.destroy), finalize(() => {
        this.controlBusy.set(false);
        this.state.refreshProjection();
      })).subscribe({
        error: () => this.overlay.showAnswerNote('Chưa xác nhận tạm dừng.'),
      });
      return;
    }
    this.requestContinuation(id, deviceId);
  }

  chooseWindow(id: string, choice: WindowChoice): void {
    const device = this.state.selectedDeviceId();
    if (!device || this.windowChoiceTurn() !== id || this.resumeConsent() || this.activeApproval() ||
        this.showOneTimeConsent() || this.controlBusy() || this.sending()) return;
    this.requestContinuation(id, device, choice);
  }

  private requestContinuation(id: string, deviceId: string, choice?: WindowChoice): void {
    const provider = providerForModel(this.state.selectedModel());
    const mode = this.cloudConsents.values().find(item => item.provider === provider)?.mode;
    if (mode === 'NEVER' || !mode) {
      this.cloudConsents.refresh();
      this.overlay.showAnswerNote('Chưa có quyền dùng AI đám mây.');
      return;
    }
    if (!this.cloudConsents.always(provider)) {
      this.resumeConsent.set({ turnId: id, deviceId, epoch: this.stopModel.currentEpoch(), choice });
      return;
    }
    this.continueTask(id, deviceId, false, choice);
  }

  confirmResume(): void {
    const consent = this.resumeConsent();
    this.resumeConsent.set(null);
    if (!consent || consent.epoch !== this.stopModel.currentEpoch()) return;
    this.continueTask(consent.turnId, consent.deviceId, true, consent.choice);
  }

  private continueTask(id: string, deviceId: string, consent: boolean, choice?: WindowChoice): void {
    if ((choice ? this.windowChoiceTurn() !== id : this.pauseAction() !== 'resume') ||
        this.state.coordinatorProjection()?.runId !== id ||
        this.state.selectedDeviceId() !== deviceId || this.controlBusy() || this.activeApproval() ||
        this.sending() || this.stopModel.wasTurnCancelled(id)) return;
    const epoch = this.stopModel.beginSend();
    this.controlBusy.set(true);
    const request = choice
      ? this.chat.chooseWindow(id, deviceId, crypto.randomUUID(), choice, consent)
      : this.chat.resume(id, deviceId, crypto.randomUUID(), consent);
    request.pipe(
      takeUntilDestroyed(this.destroy),
      finalize(() => { this.controlBusy.set(false); this.state.refreshProjection(); }),
    ).subscribe({
      next: turn => this.cancelIfStoppedWhileSending(epoch, turn.id),
      error: () => {
        if (!this.stopModel.shouldCancelLateTurn(epoch)) this.overlay.showAnswerNote('Chưa thể tiếp tục. Hãy kiểm tra cửa sổ và kết nối.');
      },
    });
  }

  private cancelIfStoppedWhileSending(sendEpoch: number, id: string): void {
    if (!this.stopModel.shouldCancelLateTurn(sendEpoch)) return;
    const epoch = this.stopModel.currentEpoch();
    if (!this.stopModel.recordLateTurnCancel(epoch)) return;
    this.stopStatusMessage.set(this.stopModel.snapshot().message);
    this.chat.cancel(id).pipe(takeUntilDestroyed(this.destroy)).subscribe({
      next: () => this.stopStatusMessage.set(this.stopModel.recordAck(epoch, true).message),
      error: () => this.stopStatusMessage.set(this.stopModel.recordAck(epoch, false).message),
    });
  }

  onStopActivation(event: MouseEvent): void {
    event.stopPropagation();
    if (!activatesStop(event)) return;
    event.preventDefault();
    this.emergencyStop('ui', event);
  }

  emergencyStop(source: StopSource = 'ui', event?: Event): void {
    event?.stopPropagation();
    this.resumeConsent.set(null);
    // Fence visible approvals locally; Stop does not fabricate a server DENIED receipt.
    this.stoppedApprovalIds.update(ids => new Set([...ids, ...this.pendingApprovals().map(req => req.id)]));
    this.sending.set(false);
    const activeTurnIds = this.state
      .turns()
      .filter((t) => t.status === 'QUEUED' || t.status === 'RUNNING' || t.status === 'WAITING_TOOL')
      .map((t) => t.id);
    const projected = this.state.coordinatorProjection();
    if (projected?.canStop && projected.runId && projected.conversationId === this.state.activeConversationId()) {
      activeTurnIds.push(projected.runId);
    }
    const deviceId = this.state.selectedDeviceId();
    const stopPlan = this.stopModel.beginStop(activeTurnIds, Boolean(deviceId));
    this.stopStatusMessage.set(this.stopModel.snapshot().message);

    for (const turnId of stopPlan.turnIds) {
      this.chat.cancel(turnId).pipe(takeUntilDestroyed(this.destroy)).subscribe({
        next: () => this.stopStatusMessage.set(this.stopModel.recordAck(stopPlan.epoch, true).message),
        error: () => this.stopStatusMessage.set(this.stopModel.recordAck(stopPlan.epoch, false).message),
      });
    }
    this.voice.cancel();
    void this.overlay.clearAll();
    if (this.stopModel.shouldNotifyNative(source) && this.state.isDesktopShell()) {
      this.state.triggerDesktopEmergencyStop();
    }
    if (stopPlan.stopSpeech && deviceId) {
      this.speech.stop(deviceId).pipe(takeUntilDestroyed(this.destroy)).subscribe({
        next: () => this.stopStatusMessage.set(this.stopModel.recordAck(stopPlan.epoch, true).message),
        error: () => this.stopStatusMessage.set(this.stopModel.recordAck(stopPlan.epoch, false).message),
      });
    }
    this.state.refreshProjection();
  }

  private releaseDragPointer(event: PointerEvent): void {
    const host = this.dragCaptureHost;
    if (host?.hasPointerCapture?.(event.pointerId)) host.releasePointerCapture(event.pointerId);
    this.dragCaptureHost = null;
  }

  onPillPointerDown(event: PointerEvent): void {
    const target = event.target as HTMLElement | null;
    if (event.button !== 0 || target?.closest('input, .mic-btn, .stop-btn, .orb-hover-controls')) return;
    event.preventDefault(); // Preserve input focus while its orb is used as the drag handle.
    this.dragPointerId = event.pointerId;
    this.isDragging.set(false);
    this.didDrag = false;
    this.dragStartX = event.clientX;
    this.dragStartY = event.clientY;
    this.dragCaptureHost = target?.closest<HTMLElement>('.orb-trigger-btn') ?? event.currentTarget as HTMLElement;
    this.dragCaptureHost?.setPointerCapture?.(event.pointerId);
  }

  onPillPointerMove(event: PointerEvent): void {
    if (event.pointerId !== this.dragPointerId || (event.buttons & 1) === 0) return;
    if (Math.hypot(event.clientX - this.dragStartX, event.clientY - this.dragStartY) <= 6) return;
    if (this.state.isDesktopShell() && this.state.supportsAmbientDrag()) {
      if (this.didDrag) return;
      this.didDrag = true;
      this.releaseDragPointer(event); // Hand capture to the native OS move loop exactly once.
      this.state.startAmbientDrag();
      return;
    }
    this.didDrag = true;
    this.isDragging.set(true);
    this.dragX.set(Math.max(48, Math.min(window.innerWidth - 48, event.clientX)));
  }

  onPillPointerUp(event: PointerEvent): void {
    if (event.pointerId !== this.dragPointerId) return;
    this.releaseDragPointer(event);
    this.dragPointerId = null;
    if (!this.didDrag) return;
    if (!this.state.isDesktopShell()) {
      this.isDragging.set(false);
      this.dragX.set(null);
      this.state.setDockPosition(computeDockSnap(event.clientX, window.innerWidth));
    }
  }

  onPillPointerCancel(event: PointerEvent): void {
    this.releaseDragPointer(event);
    this.dragPointerId = null;
    this.isDragging.set(false);
    this.dragX.set(null);
  }

  @HostListener('window:nexa-toggle-text-mode')
  onNativeToggleText(): void {
    this.setTextMode(!this.textMode());
  }

  @HostListener('window:nexa-emergency-stop')
  onNativeEmergencyStop(): void {
    this.emergencyStop('native');
  }

  @HostListener('window:nexa-dock-snap', ['$event'])
  onNativeDockSnap(event: Event): void {
    const detail = (event as CustomEvent<{ pos?: string; settled?: boolean }>).detail;
    const pos = detail?.pos;
    if (detail?.settled) { this.didDrag = false; this.dragPointerId = null; this.dragSettledRevision.update(n => n + 1); }
    if (pos === 'left' || pos === 'center' || pos === 'right') {
      this.state.dockPosition.set(pos);
    }
  }

  @HostListener('window:nexa-prefs-updated', ['$event'])
  onPrefsUpdated(event: Event): void {
    this.state.applyRemoteSkydivePreferences((event as CustomEvent).detail);
  }

  @HostListener('window:nexa-orb-gaze', ['$event'])
  onOrbGaze(event: Event): void {
    const detail = (event as CustomEvent<{ x?: number; y?: number }>).detail;
    if (typeof detail?.x === 'number') this.gazeX.set(Math.max(-1, Math.min(1, detail.x)));
    if (typeof detail?.y === 'number') this.gazeY.set(Math.max(-1, Math.min(1, detail.y)));
  }

  @HostListener('document:keydown', ['$event'])
  onGlobalKeyDown(event: KeyboardEvent): void {
    if (event.isComposing || event.keyCode === 229) return;
    if (event.ctrlKey && !event.altKey && !event.metaKey && !event.shiftKey && event.code === 'Space') {
      event.preventDefault();
      if (!this.state.trayHost) this.dockHidden.update((h) => !h);
      return;
    }
    if (event.ctrlKey && !event.altKey && !event.metaKey && !event.shiftKey && event.key.toLowerCase() === 'd') {
      event.preventDefault();
      if (!this.state.trayHost) this.setTextMode(!this.textMode());
      return;
    }
    if (event.key === 'Enter') {
      const req = this.activeApproval();
      if (req) {
        event.preventDefault();
        this.decideApproval(req.id, true);
      } else if (this.showOneTimeConsent()) {
        event.preventDefault();
        this.acceptFirstTimeConsent();
      }
      return;
    }
    if (event.key === 'Escape') {
      if (event.repeat) return;
      const req = this.activeApproval();
      if (req) {
        event.preventDefault();
        this.decideApproval(req.id, false);
        return;
      }
      if (this.resumeConsent()) {
        event.preventDefault();
        this.resumeConsent.set(null);
        return;
      }
      if (this.showOneTimeConsent()) {
        event.preventDefault();
        this.dismissFirstTimeConsent();
        return;
      }
      if (this.textMode()) {
        this.setTextMode(false);
        return;
      }
      // Only the native hook can distinguish injected keys from a physical Esc in WebView2.
      if (this.state.trayHost || !event.isTrusted) return;
      const now = Date.now();
      if (isDoubleEscape(now, this.lastEscMs)) {
        this.lastEscMs = null;
        this.emergencyStop('hotkey');
      } else {
        this.lastEscMs = now;
      }
    }
  }
}
