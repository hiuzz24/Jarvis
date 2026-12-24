import { AdvisoryPanel } from './advisory-panel';
import { WorkflowService } from '../../core/services/workflow-service';
import { HttpErrorResponse } from '@angular/common/http';
import { OrbDeck } from '../ambient/ambient';
import { AmbientStatusComponent } from '../ambient/ambient-status';
import { Router, RouterOutlet } from '@angular/router';
import { commandEdge } from '../../core/design/command-surface';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  OnDestroy,
  signal,
  TemplateRef,
  viewChild,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, finalize, of, switchMap } from 'rxjs';

import {
  buildApprovalQueue,
  buildComposerStatus,
} from '../../core/chat/approval-dock-model';
import {
  buildTurnCopyText,
  canCancelTurnStatus,
  mergeCancelledTurn,
  PendingSendEntry,
  reconcilePendingSend,
  reconcilePendingSendOnConversationChange,
  resolveConsentDecision,
  resolveSendFailureTransition,
} from '../../core/chat/transcript-model';
import { searchPresentation } from '../../core/models/search-presentation';
import { ToolRequest, toolProgress } from '../../core/models/tool';
import { knownToolError, toolHttpError, toolsVi } from '../../core/models/tool-vi';
import { isNativePlaybackWarning, turnError } from '../../core/models/turn-error';
import { requestError } from '../../core/services/auth-service';
import {
  ChatModel,
  ChatService,
  modelDisplayName,
  Provider,
  providerForModel,
  Turn,
} from '../../core/services/chat-service';
import { CloudConsentService } from '../../core/services/cloud-consent-service';
import { DeviceFeed } from '../../core/services/device-feed';
import { SpeechService } from '../../core/services/speech-service';
import { ToolService } from '../../core/services/tool-service';
import { VoiceSessionService } from '../../core/services/voice-session-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { ReportCommandIssue } from '../../shared/report-command-issue';
import { JarvisIcon } from '../../shared/icon';
import { MarkdownView } from '../../shared/markdown-view';
import { NexaSearchResultsComponent } from '../../shared/search-results';
import { NexaTaskSummaryComponent } from '../../shared/task-summary';
import { NexaComposerComponent } from '../../shared/ui/nexa-composer';
import { NexaApprovalCardComponent } from '../tools/approval-card';
import { NexaConsentCardComponent } from '../tools/consent-card';

const TURN_ERRORS: Record<string, string> = {
  PROVIDER_UNAVAILABLE: 'Nhà cung cấp AI hiện không khả dụng.',
  PROVIDER_TIMEOUT: 'Nhà cung cấp AI phản hồi quá thời gian chờ.',
  PROVIDER_AUTH: 'Nhà cung cấp Cloud từ chối xác thực.',
  PROVIDER_QUOTA: 'Đã hết hạn mức Cloud AI.',
  PROVIDER_RATE_LIMIT: 'Nhà cung cấp đang giới hạn tốc độ yêu cầu.',
  CLOUD_RATE_LIMIT: 'Đã đạt giới hạn tốc độ gọi Cloud của NEXA.',
  CLOUD_TOKEN_BUDGET: 'Đã đạt ngân sách token trong ngày.',
  SENSITIVE_CONTENT: 'Yêu cầu bị chặn vì chứa mẫu thông tin nhạy cảm.',
  CLOUD_CONSENT_REQUIRED: 'Hãy xác nhận gửi dữ liệu Cloud trước khi thực hiện yêu cầu này.',
  CAPABILITY_UNSUPPORTED: 'Tác vụ này hiện vượt quá phạm vi công cụ được hỗ trợ.',
};

@Component({
  selector: 'jarvis-dashboard',
  imports: [AmbientStatusComponent, MarkdownView, NexaApprovalCardComponent, NexaComposerComponent,
    NexaConsentCardComponent, RouterOutlet, NexaTaskSummaryComponent  ],
  host: {
    '[class.folded]': '!deck.open()',
    '[hidden]': 'deck.open() && state.historyDrawerOpen()',
  },
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dashboard.html',
  styleUrl: './dashboard.scss',
})
export class Dashboard implements OnDestroy {
  readonly deck = inject(OrbDeck);
  private readonly router = inject(Router);
  private readonly toolApi = inject(ToolService);
  private readonly chatApi = inject(ChatService);
  private readonly speechApi = inject(SpeechService);
  private readonly destroy = inject(DestroyRef);

  private readonly scrollViewport = viewChild<ElementRef<HTMLElement>>('scrollViewport');
  private readonly composer = viewChild(NexaComposerComponent);
  private readonly dockControls = viewChild.required<TemplateRef<unknown>>('dockControls');
  private readonly floatingStatus = viewChild.required<TemplateRef<unknown>>('floatingStatus');
  private readonly statusCard = viewChild(AmbientStatusComponent);

  readonly feed = inject(DeviceFeed);
  readonly workflows = inject(WorkflowService);
  private expanded = '';
  previewRoutine(command: string) {
    this.workflows.shareDraft(command);
    this.expanded = command;
    this.pendingConsentText.set(null);
    this.draft.set(command);
  }

  readonly voice = inject(VoiceSessionService);
  readonly cloudConsents = inject(CloudConsentService);
  readonly state = inject(WorkspaceState);

  readonly model = computed<ChatModel>(() => this.state.selectedModel());
  readonly provider = computed<Provider>(() => providerForModel(this.model()));
  readonly modelReady = computed(
    () => this.model() !== 'mock-fixed' && this.state.providers().some((p) => p.model === this.model()),
  );

  readonly draft = this.state.ambientTextDraft;
  readonly pendingConsentText = this.deck.pendingConsent;
  readonly pendingSend = signal<PendingSendEntry | null>(null);
  readonly sending = this.deck.sending;
  readonly cancellingTurnId = signal<string | null>(null);
  readonly commandError = signal('');
  readonly copiedTurnId = signal<string | null>(null);
  readonly replayingTurnId = signal<string | null>(null);

  readonly selectedApprovalId = signal<string | null>(null);
  readonly approvalCollapsed = signal(false);
  private readonly locallyDecidedIds = signal<ReadonlySet<string>>(new Set());
  readonly deciding = signal(false);
  readonly decisionError = signal('');

  private retry?: { fingerprint: string; key: string };
  private readonly seenApprovalIds = new Set<string>();
  private lastScrollSignature = '';

  readonly turns = this.state.turns;
  readonly activeConversationId = this.state.activeConversationId;
  readonly isEmptyConversation = computed(
    () => this.turns().length === 0 && this.pendingSend() === null,
  );

  readonly activeTurn = computed<Turn | null>(() => {
    const list = this.turns();
    for (let i = list.length - 1; i >= 0; i--) {
      if (canCancelTurnStatus(list[i].status)) return list[i];
    }
    return null;
  });

  readonly turnActive = computed(() => Boolean(this.activeTurn()));

  readonly voiceEnabled = computed(
    () => this.state.speechConfigured() && (this.state.voiceSettings()?.enabled ?? false),
  );

  readonly pendingApprovals = computed<ToolRequest[]>(() => {
    if (!this.state.orbHost && this.state.isDesktopShell() && (location.pathname === '/ambient') !== (this.state.approvalSurface() === 'ambient')) {
      return [];
    }
    return buildApprovalQueue(this.feed.toolHistory(), this.locallyDecidedIds());
  });

  readonly edge = computed(() => commandEdge(
    this.state.aiState(),
    this.pendingApprovals().length > 0 || this.pendingConsentText() !== null,
    this.sending() || this.turnActive(),
  ));

  readonly approvalVideoTitles = computed<Readonly<Record<string, string>>>(() => {
    const map: Record<string, string> = {};
    const task = this.state.latestTask();
    if (task?.steps) {
      for (const step of task.steps) {
        if (!step.requestId) continue;
        const rawTitle = step.verifiedResult?.['_selectedTitle'] ?? step.arguments?.['title'];
        if (typeof rawTitle === 'string' && rawTitle.trim()) {
          map[step.requestId] = rawTitle.trim();
        }
      }
    }
    return map;
  });

  readonly availableModels = computed(() => {
    const seen = new Set<string>();
    const options: { readonly value: string; readonly label: string }[] = [];
    for (const p of this.state.providers()) {
      if (!p.available || seen.has(p.model)) continue;
      seen.add(p.model);
      options.push({ value: p.model, label: modelDisplayName(p.model) });
    }
    const current = this.model();
    if (current && current !== 'mock-fixed' && !seen.has(current) && this.modelReady()) {
      options.push({ value: current, label: modelDisplayName(current) });
    }
    return options;
  });

  readonly composerStatus = computed(() => {
    const active = this.activeTurn();
    if (this.deck.privateTask() && !this.deck.hasDecision()) {
      return {tone: 'warn' as const, text: 'Đã tạm dừng · Chờ bạn thao tác', active: false, pulse: false};
    }
    return buildComposerStatus({
      pendingApprovalCount: this.pendingApprovals().length,
      consentOpen: this.pendingConsentText() !== null,
      consentProvider: this.provider(),
      sending: this.sending(),
      pendingSendUncertain: this.pendingSend()?.state === 'uncertain_reconnect',
      activeTurnStatus: active?.status ?? null,
      taskSteps: active ? this.taskForTurn(active)?.steps ?? null : null,
      runningToolCode: this.state.activeRunningTool()?.toolCode ?? null,
      serverConnected: this.feed.connected(),
      deviceOnline: this.state.deviceOnline(),
      hasDevice: this.state.devices().length > 0,
    });
  });

  constructor() {
    effect(() => this.deck.controls.set(this.dockControls()));
    effect(() => this.deck.status.set(this.floatingStatus()));
    this.deck.stopRequested.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      if (this.deck.hasDecision() || this.deck.privateTask()) return;
      if (this.state.listeningActive() || this.voice.progress()) this.voice.cancel();
      else if (this.deck.speaking()) this.statusCard()?.stopSpeech(false);
      else this.stopActiveTurn();
    });
    effect(() => {
      if (!this.deck.focusRequest() || !this.deck.visible() || this.deck.compact() || this.deck.open()) return;
      this.composer()?.focus();
    });
    effect(() => {
      this.deck.hasApproval.set(this.pendingApprovals().length > 0);
      this.deck.hasTurn.set(this.turnActive());
    });
    effect((cleanup) => {
      if (!this.deck.open() || !this.deck.conversationVisible()) return;
      const frame = requestAnimationFrame(() => {
        const viewport = this.scrollViewport()?.nativeElement;
        if (viewport) viewport.scrollTop = viewport.scrollHeight;
        const active = document.activeElement;
        if (!this.deck.hasDecision() && (!active || active === document.body || active.closest('nexa-orb'))) {
          this.composer()?.focus();
        }
      });
      cleanup(() => cancelAnimationFrame(frame));
    });
    effect(() => {
      const change=this.workflows.sharedDraft();
      if(!change)return;
      untracked(()=>{
        this.workflows.sharedDraft.set(null);
        if(change.conversation!==this.state.activeConversationId())return;
        const row=this.workflows.rows().find(r=>r.id===change.id && r.spec.enabled);
        if(!row)return;
        const command=row.spec.command;
        if(change.consumed){
          if(this.expanded!==command || this.draft()!==command)return;
          this.expanded='';
          this.draft.set('');
        }else{
          if(this.draft() || this.pendingConsentText())return;
          this.expanded=command;
          this.draft.set(command);
        }
        this.pendingConsentText.set(null);
      });
    });
    effect(() => {
      this.workflows.scope();
      this.state.activeConversationId();
      if (this.expanded) {
        if (this.draft() === this.expanded) this.draft.set('');
        this.expanded = '';
        this.pendingConsentText.set(null);
      }
    });
    let prevConvId = this.activeConversationId();
    effect(() => {
      const nextId = this.activeConversationId();
      if (nextId !== prevConvId) {
        const hadPrev = prevConvId;
        prevConvId = nextId;
        const nextPending = reconcilePendingSendOnConversationChange(
          this.pendingSend(),
          hadPrev,
          nextId,
          this.sending(),
        );
        this.pendingSend.set(nextPending);
        this.pendingConsentText.set(null);
        this.commandError.set('');
      }
    });

    // Clear uncertain/sending placeholder once authoritative server turns catch up
    effect(() => {
      const list = this.turns();
      const convId = this.activeConversationId();
      const currentPending = this.pendingSend();
      if (currentPending && !this.sending()) {
        const reconciled = reconcilePendingSend(currentPending, list, convId);
        if (reconciled !== currentPending) {
          this.pendingSend.set(reconciled);
        }
      }
    });

    effect(() => {
      const list = this.turns();
      const pendingKey = this.pendingSend()?.localId ?? '';
      const signature = `${list.length}:${list.at(-1)?.id ?? ''}:${pendingKey}`;
      if (signature !== this.lastScrollSignature) {
        this.lastScrollSignature = signature;
        queueMicrotask(() => {
          const el = this.scrollViewport()?.nativeElement;
          if (el) el.scrollTop = el.scrollHeight;
        });
      }
    });

    // Prune local optimistic approval locks once server feed updates status
    effect(() => {
      const history = this.feed.toolHistory();
      const decided = this.locallyDecidedIds();
      if (decided.size === 0) return;
      const stillPending = new Set(
        history.filter((t) => t.status === 'PENDING_APPROVAL').map((t) => t.id),
      );
      let changed = false;
      const next = new Set<string>();
      for (const id of decided) {
        if (stillPending.has(id)) next.add(id);
        else changed = true;
      }
      if (changed) {
        this.locallyDecidedIds.set(next);
      }
    });

    // Auto-expand newly arriving pending approvals inside the non-blocking dock
    effect(() => {
      const queue = this.pendingApprovals();
      const newItems = queue.filter((item) => !this.seenApprovalIds.has(item.id));
      if (newItems.length > 0) {
        for (const item of newItems) this.seenApprovalIds.add(item.id);
        this.decisionError.set('');
        this.approvalCollapsed.set(false);
        if (!this.selectedApprovalId() || !queue.some((item) => item.id === this.selectedApprovalId())) {
          this.selectedApprovalId.set(newItems[0].id);
        }
      }
      if (queue.length === 0) {
        this.decisionError.set('');
      }
    });
  }

  ngOnDestroy(): void {
    this.state.chatThinking.set(false);
    this.state.lastChatError.set(false);
  }

  sendCommand(explicitConsent = false): void {
    if (!this.modelReady() || this.sending()) return;
    const routine = this.workflows.match(this.draft());
    if (routine && this.expanded !== this.draft()) {
      this.previewRoutine(routine.spec.command);
      return;
    }
    const consent = resolveConsentDecision({
      draft: this.draft(),
      provider: this.provider(),
      alwaysConsented: this.cloudConsents.always(this.provider()),
      explicitConsent,
      pendingConsentText: this.pendingConsentText(),
    });
    if (consent.action === 'ignore' || !consent.content) {
      this.pendingConsentText.set(consent.nextPendingConsentText);
      return;
    }
    if (consent.action === 'require_consent') {
      this.pendingConsentText.set(consent.nextPendingConsentText);
      this.commandError.set('');
      return;
    }

    const content = consent.content;
    const payload = {
      content,
      provider: this.provider(),
      model: this.model(),
      deviceId: this.state.selectedDeviceId() || null,
      cloudConsent: explicitConsent,
    };
    const existingId = this.activeConversationId();
    const knownTurnIds = this.turns().map((t) => t.id);
    const fingerprint = JSON.stringify({ id: existingId, ...payload });
    const key = this.retry?.fingerprint === fingerprint ? this.retry.key : crypto.randomUUID();
    this.retry = { fingerprint, key };

    this.deck.fold();
    this.sending.set(true);
    this.state.voiceCancelled.set(false);
    this.commandError.set('');
    this.pendingSend.set({
      localId: key,
      conversationId: existingId,
      content,
      state: 'sending',
      createdAt: Date.now(),
      knownTurnIds,
    });
    if (this.draft().trim() === content) {
      this.workflows.shareDraft(this.draft(),true);
      this.draft.set('');
    }

    const targetConv$ = existingId
      ? of(existingId)
      : this.chatApi.create(content.slice(0, 48)).pipe(
          switchMap((c) => {
            this.state.conversations.update((prev) => [c, ...prev]);
            this.state.setActiveConversation(c.id);
            return of(c.id);
          }),
        );

    targetConv$
      .pipe(
        switchMap((convId) => this.chatApi.send(convId, payload, key)),
        takeUntilDestroyed(this.destroy),
        finalize(() => this.sending.set(false)),
      )
      .subscribe({
        next: (turn) => {
          this.state.chatThinking.set(turn.status === 'QUEUED' || turn.status === 'RUNNING');
          if (turn.status === 'SUCCEEDED') this.deck.transient.set('result');
          this.state.lastChatError.set(false);
          this.state.lastChatErrorMessage.set('');
          this.state.latestTask.set(null);
          this.retry = undefined;
          this.pendingSend.set(null);
          this.pendingConsentText.set(null);
          this.state.dismissAmbientOutcome(null);
          this.state.turns.update((items) =>
            items.some((i) => i.id === turn.id) ? items : [...items, turn],
          );
          this.state.chatThinking.set(turn.status === 'QUEUED' || turn.status === 'RUNNING');
        },
        error: (err: unknown) => {
          this.state.chatThinking.set(this.turnActive());
          this.deck.transient.set('failure');
          const httpStatus = err instanceof HttpErrorResponse ? err.status : null;
          const timedOut = err instanceof Error && err.name === 'TimeoutError';
          const transition = resolveSendFailureTransition({
            failure: {
              httpStatus,
              serverConnected: this.feed.connected(),
              timedOut,
            },
            content,
            currentDraft: this.draft(),
            currentPendingSend: this.pendingSend(),
            currentPendingConsentText: this.pendingConsentText(),
            localId: key,
            conversationId: this.activeConversationId(),
            knownTurnIds,
            now: Date.now(),
          });

          this.pendingConsentText.set(transition.nextPendingConsentText);
          this.pendingSend.set(transition.nextPendingSend);
          if (transition.nextDraft !== this.draft()) {
            this.draft.set(transition.nextDraft);
          }
          if (transition.clearRetryKey) {
            this.retry = undefined;
          }

          if (transition.outcome === 'uncertain_reconnect') {
            this.state.lastChatErrorMessage.set(
              'Không rõ yêu cầu đã tới máy chủ hay chưa. Đang chờ kết nối lại.',
            );
            return;
          }

          const msg = requestError(err, 'Không thể gửi yêu cầu tới NEXA.');
          this.commandError.set(msg);
          this.state.lastChatErrorMessage.set(msg);
        },
      });
  }

  confirmCloudConsent(): void {
    this.sendCommand(true);
  }

  cancelCloudConsent(): void {
    this.pendingConsentText.set(null);
  }

  restorePendingToComposer(content: string): void {
    this.pendingSend.set(null);
    this.commandError.set('');
    this.draft.set(content);
    this.composer()?.focus();
  }

  dismissPendingSend(): void {
    this.pendingSend.set(null);
  }

  stopActiveTurn(): void {
    const turn = this.activeTurn();
    if (turn) this.cancelTurn(turn);
  }

  cancelTurn(turn: Turn): void {
    if (!canCancelTurnStatus(turn.status) || this.cancellingTurnId()) return;
    this.cancellingTurnId.set(turn.id);
    this.chatApi
      .cancel(turn.id)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.cancellingTurnId.set(null)),
      )
      .subscribe({
        next: (cancelled) => {
          this.state.turns.update((items) => {
            if (!items.some((i) => i.id === cancelled.id)) return [...items, cancelled];
            return items.map((i) => (i.id === cancelled.id ? mergeCancelledTurn(i, cancelled) : i));
          });
          this.state.chatThinking.set(
            this.state.turns().some((t) => t.status === 'QUEUED' || t.status === 'RUNNING'),
          );
        },
        error: (err: unknown) =>
          this.commandError.set(requestError(err, 'Không thể hủy lượt xử lý.')),
      });
  }

  canCancel(turn: Turn): boolean {
    return canCancelTurnStatus(turn.status);
  }

  // Suggestions are drafts only. They never send a command or dismiss a pending decision.
  suggest(text: string): void {
    if (this.draft() || this.sending() || this.pendingConsentText() || this.pendingApprovals().length) return;
    this.draft.set(text);
    this.composer()?.focus();
  }

  currentTool(turn: Turn): ToolRequest | null {
    if (!turn.tool) return null;
    const live = this.feed.toolHistory().find((t) => t.id === turn.tool?.id);
    return live && toolProgress[live.status] >= toolProgress[turn.tool.status] ? live : turn.tool;
  }

  presented(text: string | null, turn: Turn): string {
    return searchPresentation(text, turn, this.taskForTurn(turn), this.currentTool(turn));
  }

  taskForTurn(turn: Turn) {
    const task = this.state.latestTask();
    return task && task.id === turn.id ? task : null;
  }

  showReplyProse(turn: Turn): boolean {
    if (!turn.reply) return false;
    if (turn.errorCode && turn.reply === `AI chưa hoàn tất yêu cầu (${turn.errorCode}).`) {
      return false;
    }
    if (turn.errorCode && turn.reply === this.turnErrorText(turn)) {
      return false;
    }
    return true;
  }

  showStandaloneTurnError(turn: Turn): boolean {
    const code = turn.errorCode;
    if (!code || isNativePlaybackWarning(code)) return false;
    const task = this.taskForTurn(turn);
    const tool = this.currentTool(turn);
    if (!task && !tool) return true;
    const stepHasCode = Boolean(task?.steps?.some((s) => s.errorCode === code));
    const toolHasCode = tool?.errorCode === code;
    return !(stepHasCode || toolHasCode);
  }

  copyableText(turn: Turn): string {
    return buildTurnCopyText({ reply: turn.reply, toolResult: turn.toolResult });
  }

  openApproval(req: ToolRequest): void {
    this.decisionError.set('');
    this.selectedApprovalId.set(req.id);
    this.approvalCollapsed.set(false);
  }

  decide(event: { readonly request: ToolRequest; readonly allow: boolean | 'trust' }): void {
    const approval = event.request.approval;
    if (!approval || this.deciding()) return;
    this.deciding.set(true);
    this.decisionError.set('');
    this.toolApi
      .decide(approval.id, event.allow)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.deciding.set(false)),
      )
      .subscribe({
        next: (updated) => {
          if (updated.status !== 'PENDING_APPROVAL') {
            this.locallyDecidedIds.update((prev) => {
              const next = new Set(prev);
              next.add(event.request.id);
              return next;
            });
            if (this.selectedApprovalId() === event.request.id) {
              this.selectedApprovalId.set(null);
            }
          }
        },
        error: (err: unknown) => this.decisionError.set(toolHttpError(err, toolsVi.saveDecision)),
      });
  }

  selectModel(model: string): void {
    if (!this.state.providers().some((p) => p.available && p.model === model)) return;
    if (model === this.model()) return;
    this.state.setSelectedModel(model as ChatModel);
    this.pendingConsentText.set(null);
    this.commandError.set('');
  }

  openChat(): void {
    this.state.toggleHistoryDrawer(false);
    this.deck.open.set(true);
    if (this.deck.settings()) void this.router.navigateByUrl('/');
  }

  copyTurn(turn: Turn): void {
    const text = this.copyableText(turn);
    if (!text) return;
    void navigator.clipboard?.writeText(text).then(() => {
      this.copiedTurnId.set(turn.id);
      setTimeout(() => {
        if (this.copiedTurnId() === turn.id) this.copiedTurnId.set(null);
      }, 1600);
    });
  }

  replaySpeech(turn: Turn): void {
    const devId = turn.tool?.deviceId ?? this.state.selectedDeviceId();
    if (!devId || this.replayingTurnId()) return;
    this.replayingTurnId.set(turn.id);
    this.speechApi
      .replay(devId, turn.id)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.replayingTurnId.set(null)),
      )
      .subscribe({
        error: (err: unknown) =>
          this.commandError.set(requestError(err, 'Không thể phát lại giọng nói lúc này.')),
      });
  }

  resendTurn(turn: Turn): void {
    const text = turn.input.trim();
    if (!text) return;
    this.draft.set(text);
    this.pendingConsentText.set(null);
    this.commandError.set('');
    this.composer()?.focus();
  }

  describeError(code: string): string {
    return knownToolError(code) ?? TURN_ERRORS[code] ?? turnError(code);
  }

  turnErrorText(turn: Turn): string {
    const code = turn.errorCode ?? '';
    if (
      code === 'SEMANTIC_PROPOSAL_INVALID' &&
      turn.reply &&
      turn.reply !== `AI chưa hoàn tất yêu cầu (${code}).`
    ) {
      return turn.reply;
    }
    return this.describeError(code);
  }

  activateVoiceAmbient(): void {
    this.deck.startVoice(true);
  }
}
