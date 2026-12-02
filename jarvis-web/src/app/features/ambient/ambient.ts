import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  HostListener,
  inject,
  OnDestroy,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize, of, Subscription, switchMap } from 'rxjs';

import { resolveConsentDecision } from '../../core/chat/transcript-model';
import { AMBIENT_BG_NOTICE_TEXT } from '../../core/desktop/desktop-behavior-model';
import { toolHttpError } from '../../core/models/tool-vi';
import { requestError } from '../../core/services/auth-service';
import { ChatService, providerForModel } from '../../core/services/chat-service';
import { CloudConsentService } from '../../core/services/cloud-consent-service';
import { SpeechService } from '../../core/services/speech-service';
import { ToolService } from '../../core/services/tool-service';
import { VoiceSessionService } from '../../core/services/voice-session-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import type { ChibiAvatarState } from '../../shared/chibi-avatar';
import { AmbientApprovalComponent } from './ambient-approval';
import { AmbientComposerComponent } from './ambient-composer';
import type { AmbientSurfaceState, AmbientWindowSize } from './ambient-model';
import {
  ambientSize,
  canSubmitAmbientText,
  estimateComposerLines,
  formatAmbientErrorMessage,
  formatAmbientOutcomeHeadline,
  formatAmbientPartialMessage,
  sanitizeAmbientText,
} from './ambient-model';
import type { AmbientStepProgress } from './ambient-shell';
import { AmbientShellComponent } from './ambient-shell';
import { AmbientStatusComponent } from './ambient-status';
import { AmbientVoiceComponent } from './ambient-voice';

export type { AmbientSurfaceState } from './ambient-model';

@Component({
  selector: 'nexa-ambient',
  imports: [
    AmbientShellComponent,
    AmbientApprovalComponent,
    AmbientComposerComponent,
    AmbientVoiceComponent,
    AmbientStatusComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <nexa-ambient-shell
      [effectiveState]="effectiveState()"
      [assistantPhase]="state.assistantPhase()"
      [avatarState]="avatarState()"
      [avatarPaused]="avatarPaused()"
      [reduced]="state.reducedMotion()"
      [audioLevel]="state.audioLevel()"
      [serverConnected]="state.feed.connected()"
      [busyAction]="busyAction()"
      [stepProgress]="stepProgress()"
      [dragEnabled]="state.supportsAmbientDrag()"
      (hoverChanged)="hovered.set($event)"
      (startVoice)="startListening()"
      (stopVoice)="stopListening()"
      (cancelTurn)="cancelActive()"
      (stopSpeech)="stopSpeaking()"
      (openWorkspace)="openWorkspace()"
      (closeWindow)="closeAmbient()"
      (closeCompleted)="closeCompletedAmbient()"
      (startDrag)="state.startAmbientDrag()">
      @if (
        showBackgroundNotice() &&
        effectiveState() !== 'waiting_approval' &&
        effectiveState() !== 'cloud_consent'
      ) {
        <div class="bg-notice" role="status" data-ambient-drag-zone>
          <span class="bg-notice-text" data-ambient-drag-zone>{{ bgNoticeText }}</span>
          <button
            type="button"
            class="bg-notice-dismiss"
            data-no-ambient-drag
            (mousedown)="$event.stopPropagation()"
            (click)="dismissBackgroundNotice()"
            aria-label="Ẩn thông báo chạy nền">
            Đã hiểu
          </button>
        </div>
      }

      @if (effectiveState() === 'cloud_consent' || effectiveState() === 'waiting_approval') {
        <nexa-ambient-approval
          [mode]="effectiveState() === 'cloud_consent' ? 'cloud_consent' : 'waiting_approval'"
          [request]="state.pendingApproval()"
          [queueCount]="state.pendingApprovalsCount()"
          [transcript]="consentPreview()"
          [consentNotice]="consentSubNotice()"
          [actionError]="actionError()"
          [busy]="busyAction() || textSending()"
          (decide)="decideApproval($event.approvalId, $event.allow)"
          (cancelConsent)="cancelConsent()"
          (confirmConsent)="confirmConsent()" />
      } @else if (
        effectiveState() === 'listening' ||
        effectiveState() === 'speaking' ||
        effectiveState() === 'cancelled'
      ) {
        <nexa-ambient-voice
          [state]="effectiveState()"
          [liveTranscript]="sanitizedTranscript()"
          [micNotice]="micNotice()"
          [voiceNotice]="voice.notice()"
          [spokenPreview]="spokenPreview()"
          [audioLevel]="state.audioLevel()"
          [reduced]="state.reducedMotion()"
          [paused]="avatarPaused()"
          (retryListening)="startListening()" />
      } @else {
        <nexa-ambient-status
          [state]="effectiveState()"
          [reduced]="state.reducedMotion()"
          [stepProgress]="stepProgress()"
          [execLabel]="execLabel()"
          [execSubtext]="execSubtext()"
          [outcomeHeadline]="outcomeHeadline()"
          [partialMessage]="partialMessage()"
          [errorMessage]="errorMessage()"
          [offlineMessage]="offlineMessage()"
          (dismissOutcome)="dismissOutcome()"
          (openWorkspace)="openWorkspace()"
          (retryVoice)="retryListening()" />
      }

      @if (showComposer()) {
        <nexa-ambient-composer
          #ambientComposer
          [draft]="textDraft()"
          [expanded]="composerExpanded()"
          [disabled]="composerDisabled()"
          [canSend]="canSendText()"
          [showMic]="showComposerMic()"
          [idleMode]="effectiveState() === 'idle'"
          [errorText]="textError()"
          (draftChange)="onDraftChange($event)"
          (expandedChange)="onComposerExpandedChange($event)"
          (linesChange)="composerLines.set($event)"
          (voiceClick)="startListening()"
          (submitText)="sendTextMessage(false)" />
      }
    </nexa-ambient-shell>
  `,
  styles: `
    :host {
      display: flex;
      flex: 1 1 0;
      width: 100%;
      max-width: 100%;
      min-width: 0;
      height: 100%;
      overflow: hidden;
    }

    .bg-notice {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--nx-space-2);
      padding: 4px var(--nx-space-2);
      border-radius: var(--nx-radius-sm);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-info-subtle);
      color: var(--nx-text);
      font-size: 11px;
      line-height: 1.3;
    }

    .bg-notice-text {
      flex: 1 1 0;
      min-width: 0;
    }

    .bg-notice-dismiss {
      border: 0;
      border-radius: var(--nx-radius-sm);
      background: var(--nx-control-bg);
      color: var(--nx-text-strong);
      padding: 2px 6px;
      font-size: 11px;
      font-weight: 500;
      white-space: nowrap;
      cursor: pointer;
      flex-shrink: 0;
    }

    .bg-notice-dismiss:hover {
      background: var(--nx-control-hover);
    }

    .bg-notice-dismiss:focus-visible {
      outline: var(--nx-focus);
      outline-offset: 2px;
    }

    @media (forced-colors: active) {
      .bg-notice {
        border-color: CanvasText;
        background: Canvas;
        color: CanvasText;
      }

      .bg-notice-dismiss {
        border: 1px solid ButtonBorder;
        background: ButtonFace;
        color: ButtonText;
      }
    }
  `,
})
export class SentientAmbientComponent implements OnDestroy {
  private readonly tools = inject(ToolService);
  private readonly chatApi = inject(ChatService);
  private readonly cloudConsents = inject(CloudConsentService);
  private readonly speech = inject(SpeechService);
  private readonly destroyRef = inject(DestroyRef);
  readonly voice = inject(VoiceSessionService);
  readonly state = inject(WorkspaceState);

  private readonly ambientComposer = viewChild<AmbientComposerComponent>('ambientComposer');

  readonly bgNoticeText = AMBIENT_BG_NOTICE_TEXT;

  readonly hovered = signal(false);
  readonly busyAction = signal(false);
  readonly actionError = signal('');
  readonly micNotice = signal('');
  private readonly awakening = signal(false);

  readonly textDraft = this.state.ambientTextDraft;
  readonly composerExpanded = signal(false);
  readonly composerLines = signal(1);
  readonly textSending = signal(false);
  readonly textError = signal('');
  readonly pendingTextConsent = signal<string | null>(null);
  readonly showBackgroundNotice = signal(false);
  readonly lastTurnFromText = signal(false);

  private completionTimer: ReturnType<typeof setTimeout> | null = null;
  private awakenTimer: ReturnType<typeof setTimeout> | null = null;
  private activeSendSub: Subscription | null = null;
  private textRetry: { fingerprint: string; key: string } | undefined;
  private previousVisible = false;
  private lastWindowSize: AmbientWindowSize | null = null;
  private lastWindowState: AmbientSurfaceState | null = null;

  readonly ambientState = this.state.ambientState;

  readonly effectiveState = computed<AmbientSurfaceState>(() => {
    if (!this.state.nativeVisible() && this.state.isDesktopShell()) {
      return 'hidden';
    }
    if (this.voice.pending() || this.pendingTextConsent() !== null) {
      return 'cloud_consent';
    }
    if (this.textSending() && this.ambientState() !== 'waiting_approval') {
      return 'thinking';
    }
    if (this.state.voiceCancelled() && this.ambientState() === 'idle') {
      return 'cancelled';
    }
    return this.ambientState();
  });

  readonly modelReady = computed(() => {
    const model = this.state.selectedModel();
    return (
      model !== 'mock-fixed' &&
      this.state.providers().some((p) => p.model === model && p.available)
    );
  });

  readonly showComposer = computed(() => {
    const eff = this.effectiveState();
    return (
      eff !== 'waiting_approval' &&
      eff !== 'cloud_consent' &&
      eff !== 'hidden' &&
      eff !== 'listening'
    );
  });

  readonly composerDisabled = computed(() => {
    const eff = this.effectiveState();
    return (
      this.textSending() ||
      eff === 'thinking' ||
      eff === 'executing' ||
      eff === 'speaking'
    );
  });

  readonly showComposerMic = computed(
    () =>
      this.effectiveState() === 'idle' ||
      (!this.composerDisabled() && this.effectiveState() !== 'cancelled'),
  );

  readonly canSendText = computed(() =>
    canSubmitAmbientText(this.textDraft(), this.composerDisabled()),
  );

  readonly avatarPaused = computed(
    () => !this.state.nativeVisible() && this.state.isDesktopShell(),
  );

  readonly avatarState = computed<ChibiAvatarState>(() => {
    if (this.avatarPaused()) return 'hidden';
    if (this.awakening()) return 'awakening';
    const eff = this.effectiveState();
    if (eff === 'cloud_consent') return 'cloud_consent';
    if (eff === 'cancelled') return 'cancelled';
    return eff;
  });

  readonly stepProgress = computed<AmbientStepProgress | null>(() => {
    const task = this.state.latestTask();
    if (!task?.steps?.length) return null;
    const total = task.steps.length;
    const done = task.steps.filter((s) => s.state === 'SUCCEEDED').length;
    const percent = Math.round((done / total) * 100);
    return { done, total, percent };
  });

  readonly sanitizedTranscript = computed(() =>
    sanitizeAmbientText(this.state.liveTranscript(), '', 160),
  );

  readonly consentPreview = computed(() => {
    const pendingText = this.pendingTextConsent();
    if (pendingText !== null) {
      return sanitizeAmbientText(pendingText, '', 160);
    }
    return this.sanitizedTranscript();
  });

  readonly consentSubNotice = computed(() => {
    if (this.pendingTextConsent() !== null) {
      return 'Tin nhắn đang chờ xác nhận Cloud AI trước khi gửi.';
    }
    return this.voice.notice();
  });

  readonly execLabel = computed(() =>
    sanitizeAmbientText(this.state.aiStateInfo().label, 'Đang xử lý yêu cầu', 72),
  );

  readonly execSubtext = computed(() => {
    const task = this.state.latestTask();
    return sanitizeAmbientText(task?.input, 'Tác vụ đang chạy trên Windows Agent', 72);
  });

  readonly spokenPreview = computed(() => {
    const turn = this.state.latestTurn();
    const raw = turn?.reply ?? turn?.toolResult;
    return sanitizeAmbientText(raw, 'Đang phát phản hồi bằng giọng nói...', 140);
  });

  readonly outcomeHeadline = computed(() => {
    const turn = this.state.latestTurn();
    const req = turn?.tool;
    return formatAmbientOutcomeHeadline({
      toolCode: req?.toolCode,
      applicationName: req?.application?.name,
      hasLaunchPid: Boolean(req?.execution?.output?.['launchPid']),
      toolResult: turn?.toolResult,
      reply: turn?.reply,
    });
  });

  readonly partialMessage = computed(() => {
    const turn = this.state.latestTurn();
    return formatAmbientPartialMessage(turn?.toolResult, turn?.reply);
  });

  readonly errorMessage = computed(() =>
    formatAmbientErrorMessage(
      this.state.lastChatErrorMessage() || this.state.aiStateInfo().detail,
    ),
  );

  readonly offlineMessage = computed(() =>
    this.state.feed.connected()
      ? 'Thiết bị Windows Agent hiện chưa sẵn sàng.'
      : 'Đang kết nối lại máy chủ NEXA...',
  );

  constructor() {
    void this.syncDesktopAmbientVisibility();

    effect(() => {
      const visible = !this.state.isDesktopShell() || this.state.nativeVisible();
      if (visible && this.state.backgroundNoticePending()) {
        this.showBackgroundNotice.set(true);
        this.state.markBackgroundNoticeSeen();
      }
    });

    effect(() => {
      const visibleNow = this.state.nativeVisible();
      if (visibleNow && !this.previousVisible && !this.state.reducedMotion()) {
        this.triggerAwakening();
      }
      this.previousVisible = visibleNow;
    });

    effect(() => {
      const eff = this.effectiveState();
      const s = this.ambientState();
      const transcriptLen = this.consentPreview().length;
      const spokenLen = eff === 'speaking' ? this.spokenPreview().length : 0;
      const errLen = this.actionError().length;
      const copyLen = Math.max(transcriptLen, spokenLen);
      const noticeVisible =
        this.showBackgroundNotice() && eff !== 'waiting_approval' && eff !== 'cloud_consent';
      const composerVisible = this.showComposer();

      const nextSize = ambientSize(
        eff,
        {
          copyLength: copyLen,
          hasError: errLen > 0,
          hasWaveform: eff === 'listening' || eff === 'speaking',
          pendingQueueCount: this.state.pendingApprovalsCount(),
          composerExpanded: composerVisible && this.composerExpanded(),
          composerLines: this.composerLines(),
          hasComposerError: composerVisible && this.textError().length > 0,
          hasBackgroundNotice: noticeVisible,
        },
        {
          previous: this.lastWindowSize,
          previousState: this.lastWindowState,
        },
      );

      if (
        !this.lastWindowSize ||
        this.lastWindowSize.width !== nextSize.width ||
        this.lastWindowSize.height !== nextSize.height
      ) {
        this.lastWindowSize = nextSize;
        this.state.resizeAmbientWindow(nextSize.width, nextSize.height);
      }
      this.lastWindowState = eff;

      if (this.completionTimer) {
        clearTimeout(this.completionTimer);
        this.completionTimer = null;
      }
      const autoHideAllowed =
        s === 'completion' &&
        !this.hovered() &&
        !this.voice.pending() &&
        !this.pendingTextConsent() &&
        !this.composerExpanded() &&
        !this.textDraft().trim() &&
        !this.lastTurnFromText() &&
        !this.showBackgroundNotice() &&
        !this.state.keepRunningOnClose();
      if (autoHideAllowed) {
        const turnId = this.state.latestTurn()?.id ?? null;
        this.completionTimer = setTimeout(() => {
          this.state.dismissAmbientOutcome(turnId);
          this.state.hideAmbientWindow();
        }, 3200);
      }
    });
  }

  ngOnDestroy(): void {
    if (this.completionTimer) clearTimeout(this.completionTimer);
    if (this.awakenTimer) clearTimeout(this.awakenTimer);
    this.activeSendSub?.unsubscribe();
  }

  onDraftChange(next: string): void {
    this.textDraft.set(next);
    if (this.textError()) {
      this.textError.set('');
    }
  }

  onComposerExpandedChange(expanded: boolean): void {
    this.composerExpanded.set(expanded);
    this.composerLines.set(expanded ? estimateComposerLines(this.textDraft()) : 1);
  }

  dismissBackgroundNotice(): void {
    this.showBackgroundNotice.set(false);
    this.state.markBackgroundNoticeSeen();
  }

  sendTextMessage(explicitConsent = false): void {
    if (this.composerDisabled()) return;

    const model = this.state.selectedModel();
    const provider = providerForModel(model);
    const consent = resolveConsentDecision({
      draft: this.textDraft(),
      provider,
      alwaysConsented: this.cloudConsents.always(provider),
      explicitConsent,
      pendingConsentText: this.pendingTextConsent(),
    });
    if (consent.action === 'ignore' || !consent.content) {
      this.pendingTextConsent.set(consent.nextPendingConsentText);
      return;
    }

    if (!this.state.feed.connected()) {
      this.pendingTextConsent.set(null);
      this.composerExpanded.set(true);
      this.textError.set('Chưa kết nối tới máy chủ NEXA.');
      return;
    }

    if (!this.modelReady()) {
      this.pendingTextConsent.set(null);
      this.composerExpanded.set(true);
      this.textError.set('Mô hình AI hiện chưa sẵn sàng. Hãy kiểm tra trong Cài đặt.');
      return;
    }

    if (consent.action === 'require_consent') {
      this.pendingTextConsent.set(consent.nextPendingConsentText);
      this.textError.set('');
      return;
    }

    const content = consent.content;
    const payload = {
      content,
      provider,
      model,
      deviceId: this.state.selectedDeviceId() || null,
      cloudConsent: explicitConsent,
    };
    const existingId = this.state.activeConversationId();
    const fingerprint = JSON.stringify({ id: existingId, ...payload });
    const key =
      this.textRetry?.fingerprint === fingerprint ? this.textRetry.key : crypto.randomUUID();
    this.textRetry = { fingerprint, key };

    this.state.setApprovalSurface('ambient');
    this.state.voiceCancelled.set(false);
    this.state.lastChatError.set(false);
    this.state.lastChatErrorMessage.set('');
    this.textError.set('');
    this.textSending.set(true);
    this.lastTurnFromText.set(true);

    const targetConv$ = existingId
      ? of(existingId)
      : this.chatApi.create(content.slice(0, 48)).pipe(
          switchMap((c) => {
            this.state.conversations.update((prev) => [c, ...prev]);
            this.state.setActiveConversation(c.id);
            return of(c.id);
          }),
        );

    this.activeSendSub?.unsubscribe();
    this.activeSendSub = targetConv$
      .pipe(
        switchMap((convId) => this.chatApi.send(convId, payload, key)),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.textSending.set(false)),
      )
      .subscribe({
        next: (turn) => {
          this.textRetry = undefined;
          this.pendingTextConsent.set(null);
          this.textError.set('');
          if (this.textDraft().trim() === content) {
            this.textDraft.set('');
          }
          this.composerExpanded.set(false);
          this.composerLines.set(1);
          this.state.dismissAmbientOutcome(null);
          this.state.turns.update((items) =>
            items.some((i) => i.id === turn.id) ? items : [...items, turn],
          );
          this.state.chatThinking.set(turn.status === 'QUEUED' || turn.status === 'RUNNING');
        },
        error: (err: unknown) => {
          this.pendingTextConsent.set(null);
          this.composerExpanded.set(true);
          if (err instanceof HttpErrorResponse && err.status >= 400 && err.status < 500) {
            this.textRetry = undefined;
          }
          const msg = requestError(err, 'Không thể gửi yêu cầu tới NEXA.');
          this.textError.set(msg);
          this.state.lastChatErrorMessage.set(msg);
        },
      });
  }

  confirmConsent(): void {
    if (this.pendingTextConsent() !== null) {
      this.sendTextMessage(true);
      return;
    }
    void this.voice.confirm();
  }

  cancelConsent(): void {
    if (this.pendingTextConsent() !== null) {
      this.pendingTextConsent.set(null);
      return;
    }
    this.voice.cancel();
  }

  private async syncDesktopAmbientVisibility(): Promise<void> {
    if (typeof fetch !== 'function' || typeof window === 'undefined') return;
    try {
      const res = await fetch('/_desktop/version', { cache: 'no-store' });
      if (res.headers.get('x-jarvis-desktop-shell') !== '1') return;
      const vis = res.headers.get('x-jarvis-ambient-visible');
      if (vis === '1') {
        window.dispatchEvent(new CustomEvent('nexa-window-visibility', { detail: true }));
      } else if (vis === '0') {
        window.dispatchEvent(new CustomEvent('nexa-window-visibility', { detail: false }));
      }
    } catch {
      // Browser mode fallback
    }
  }

  private triggerAwakening(): void {
    this.awakening.set(true);
    if (this.awakenTimer) clearTimeout(this.awakenTimer);
    this.awakenTimer = setTimeout(() => {
      this.awakening.set(false);
    }, 380);
  }

  @HostListener('window:keydown', ['$event'])
  onKeyDown(event: KeyboardEvent): void {
    if (event.isComposing || event.keyCode === 229) return;
    if (event.key !== 'Escape') return;
    if (this.pendingTextConsent() !== null) {
      this.cancelConsent();
      return;
    }
    if (this.composerExpanded()) {
      this.ambientComposer()?.collapseAndBlur();
      return;
    }
    if (this.state.listeningActive()) {
      this.stopListening();
      return;
    }
    this.closeAmbient();
  }

  closeAmbient(): void {
    this.pendingTextConsent.set(null);
    this.showBackgroundNotice.set(false);
    this.state.voiceCancelled.set(false);
    this.state.lastChatError.set(false);
    this.state.lastChatErrorMessage.set('');
    if (this.state.listeningActive()) {
      this.voice.cancel();
      this.state.voiceCancelled.set(false);
      this.state.audioLevel.set(null);
    }
    if (this.state.isDesktopShell()) {
      this.state.hideAmbientWindow();
      return;
    }
    this.openWorkspace();
  }

  closeCompletedAmbient(): void {
    this.dismissOutcome();
    this.closeAmbient();
  }

  retryListening(): void {
    this.state.lastChatError.set(false);
    this.state.lastChatErrorMessage.set('');
    this.lastTurnFromText.set(false);
    this.startListening();
  }

  startListening(): void {
    this.state.setApprovalSurface('ambient');
    this.lastTurnFromText.set(false);
    this.voice.start();
  }

  stopListening(): void {
    this.voice.cancel();
    this.state.audioLevel.set(null);
  }

  openWorkspace(): void {
    this.showBackgroundNotice.set(false);
    this.stopListening();
    this.state.switchMode('workspace', '/');
  }

  cancelActive(): void {
    const activeTurn = this.state.turns().find(
      (t) => t.status === 'QUEUED' || t.status === 'RUNNING',
    );
    if (!activeTurn || this.busyAction()) {
      this.activeSendSub?.unsubscribe();
      this.activeSendSub = null;
      this.textSending.set(false);
      this.state.chatThinking.set(false);
      return;
    }
    this.busyAction.set(true);
    this.chatApi
      .cancel(activeTurn.id)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.busyAction.set(false)),
      )
      .subscribe({
        next: () => this.state.chatThinking.set(false),
        error: () => this.state.chatThinking.set(false),
      });
  }

  stopSpeaking(): void {
    const devId = this.state.selectedDeviceId();
    if (!devId || this.busyAction()) return;
    this.busyAction.set(true);
    this.speech
      .stop(devId)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.busyAction.set(false)),
      )
      .subscribe();
  }

  decideApproval(approvalId: string, allow: boolean): void {
    if (this.busyAction()) return;
    this.busyAction.set(true);
    this.actionError.set('');
    this.tools
      .decide(approvalId, allow)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.busyAction.set(false)),
      )
      .subscribe({
        error: (err: unknown) =>
          this.actionError.set(toolHttpError(err, 'Không lưu được quyết định.')),
      });
  }

  dismissOutcome(): void {
    this.state.dismissAmbientOutcome(this.state.latestTurn()?.id ?? null);
  }

  dismissError(): void {
    this.state.lastChatError.set(false);
    this.state.lastChatErrorMessage.set('');
    if (this.state.isDesktopShell()) {
      this.state.hideAmbientWindow();
    }
  }

  dismissCancelled(): void {
    this.state.voiceCancelled.set(false);
    if (this.state.isDesktopShell()) {
      this.state.hideAmbientWindow();
    }
  }
}
