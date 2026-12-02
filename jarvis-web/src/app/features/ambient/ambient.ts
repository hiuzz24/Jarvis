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
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize } from 'rxjs';

import { toolHttpError } from '../../core/models/tool-vi';
import { ChatService } from '../../core/services/chat-service';
import { SpeechService } from '../../core/services/speech-service';
import { ToolService } from '../../core/services/tool-service';
import { VoiceSessionService } from '../../core/services/voice-session-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import type { ChibiAvatarState } from '../../shared/chibi-avatar';
import { AmbientApprovalComponent } from './ambient-approval';
import type { AmbientSurfaceState, AmbientWindowSize } from './ambient-model';
import {
  ambientSize,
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
      (hoverChanged)="hovered.set($event)"
      (startVoice)="startListening()"
      (stopVoice)="stopListening()"
      (cancelTurn)="cancelActive()"
      (stopSpeech)="stopSpeaking()"
      (openWorkspace)="openWorkspace()"
      (closeWindow)="closeAmbient()"
      (closeCompleted)="closeCompletedAmbient()">
      @if (effectiveState() === 'cloud_consent' || effectiveState() === 'waiting_approval') {
        <nexa-ambient-approval
          [mode]="effectiveState() === 'cloud_consent' ? 'cloud_consent' : 'waiting_approval'"
          [request]="state.pendingApproval()"
          [queueCount]="state.pendingApprovalsCount()"
          [transcript]="sanitizedTranscript()"
          [consentNotice]="voice.notice()"
          [actionError]="actionError()"
          [busy]="busyAction()"
          (decide)="decideApproval($event.approvalId, $event.allow)"
          (cancelConsent)="voice.cancel()"
          (confirmConsent)="voice.confirm()" />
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
  `,
})
export class SentientAmbientComponent implements OnDestroy {
  private readonly tools = inject(ToolService);
  private readonly chatApi = inject(ChatService);
  private readonly speech = inject(SpeechService);
  private readonly destroyRef = inject(DestroyRef);
  readonly voice = inject(VoiceSessionService);
  readonly state = inject(WorkspaceState);

  readonly hovered = signal(false);
  readonly busyAction = signal(false);
  readonly actionError = signal('');
  readonly micNotice = signal('');
  private readonly awakening = signal(false);

  private completionTimer: ReturnType<typeof setTimeout> | null = null;
  private awakenTimer: ReturnType<typeof setTimeout> | null = null;
  private previousVisible = false;
  private lastWindowSize: AmbientWindowSize | null = null;
  private lastWindowState: AmbientSurfaceState | null = null;

  readonly ambientState = this.state.ambientState;

  readonly effectiveState = computed<AmbientSurfaceState>(() => {
    if (!this.state.nativeVisible() && this.state.isDesktopShell()) {
      return 'hidden';
    }
    if (this.voice.pending()) {
      return 'cloud_consent';
    }
    if (this.state.voiceCancelled() && this.ambientState() === 'idle') {
      return 'cancelled';
    }
    return this.ambientState();
  });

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
      const visibleNow = this.state.nativeVisible();
      if (visibleNow && !this.previousVisible && !this.state.reducedMotion()) {
        this.triggerAwakening();
      }
      this.previousVisible = visibleNow;
    });

    effect(() => {
      const eff = this.effectiveState();
      const s = this.ambientState();
      const transcriptLen = this.sanitizedTranscript().length;
      const spokenLen = eff === 'speaking' ? this.spokenPreview().length : 0;
      const errLen = this.actionError().length;
      const copyLen = Math.max(transcriptLen, spokenLen);

      const nextSize = ambientSize(
        eff,
        {
          copyLength: copyLen,
          hasError: errLen > 0,
          hasWaveform: eff === 'listening' || eff === 'speaking',
          pendingQueueCount: this.state.pendingApprovalsCount(),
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
      if (s === 'completion' && !this.hovered() && !this.voice.pending()) {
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
    if (event.key !== 'Escape') return;
    if (this.state.listeningActive()) {
      this.stopListening();
      return;
    }
    this.closeAmbient();
  }

  closeAmbient(): void {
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
    this.startListening();
  }

  startListening(): void {
    this.state.setApprovalSurface('ambient');
    this.voice.start();
  }

  stopListening(): void {
    this.voice.cancel();
    this.state.audioLevel.set(null);
  }

  openWorkspace(): void {
    this.stopListening();
    this.state.switchMode('workspace', '/');
  }

  cancelActive(): void {
    const activeTurn = this.state.turns().find(
      (t) => t.status === 'QUEUED' || t.status === 'RUNNING',
    );
    if (!activeTurn || this.busyAction()) {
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
