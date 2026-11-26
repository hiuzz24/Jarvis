import { turnError } from '../../core/models/turn-error';
import { searchPresentation } from '../../core/models/search-presentation';
import { VoiceSessionService } from '../../core/services/voice-session-service';
import { CloudConsentService } from '../../core/services/cloud-consent-service';
import { HttpErrorResponse } from '@angular/common/http';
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
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, finalize, of, switchMap } from 'rxjs';

import { ToolRequest, toolProgress } from '../../core/models/tool';
import { knownToolError, toolHttpError, toolsVi } from '../../core/models/tool-vi';
import { requestError } from '../../core/services/auth-service';
import { ChatModel, ChatService, Provider, providerForModel, Turn } from '../../core/services/chat-service';
import { DeviceFeed } from '../../core/services/device-feed';
import { SpeechService } from '../../core/services/speech-service';
import { ToolService } from '../../core/services/tool-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { ConversationDrawer } from '../focus/conversation-drawer';
import { ApprovalDialog } from '../tools/approval-dialog';
import { NexaConsentDialogComponent } from '../tools/consent-dialog';
import { JarvisIcon } from '../../shared/icon';
import { MarkdownView } from '../../shared/markdown-view';
import { NexaSearchResultsComponent } from '../../shared/search-results';
import { NexaSilkEntityComponent } from '../../shared/silk-entity';
import { NexaTaskSummaryComponent } from '../../shared/task-summary';
import { NexaComposerComponent } from '../../shared/ui/nexa-composer';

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
  imports: [
    ApprovalDialog,
    ConversationDrawer,
    JarvisIcon,
    MarkdownView,
    NexaComposerComponent,
    NexaConsentDialogComponent,
    NexaSearchResultsComponent,
    NexaSilkEntityComponent,
    NexaTaskSummaryComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dashboard.html',
  styleUrl: './dashboard.scss',
})
export class Dashboard implements OnDestroy {
  private readonly toolApi = inject(ToolService);
  private readonly chatApi = inject(ChatService);
  private readonly speechApi = inject(SpeechService);
  private readonly destroy = inject(DestroyRef);

  private readonly dialog = viewChild(ApprovalDialog);
  private readonly scrollViewport = viewChild<ElementRef<HTMLElement>>('scrollViewport');

  readonly feed = inject(DeviceFeed);
  readonly voice = inject(VoiceSessionService);
  readonly cloudConsents = inject(CloudConsentService);
  readonly state = inject(WorkspaceState);

  readonly model = computed<ChatModel>(() => this.state.selectedModel());
  readonly provider = computed<Provider>(() => providerForModel(this.model()));
  readonly modelReady = computed(
    () => this.model() !== 'mock-fixed' && this.state.providers().some((p) => p.model === this.model()),
  );

  readonly draft = signal('');
  readonly pendingConsentText = signal<string | null>(null);
  readonly sending = signal(false);
  readonly managing = signal(false);
  readonly commandError = signal('');
  readonly copiedTurnId = signal<string | null>(null);
  readonly replayingTurnId = signal<string | null>(null);

  readonly activeReceipt = signal<ToolRequest | null>(null);
  readonly deciding = signal(false);
  readonly decisionError = signal('');

  private retry?: { fingerprint: string; key: string };
  private readonly seenApprovalIds = new Set<string>();
  private lastTurnCount = 0;

  readonly turns = this.state.turns;
  readonly conversations = this.state.conversations;
  readonly activeConversationId = this.state.activeConversationId;
  readonly isEmptyConversation = computed(() => this.turns().length === 0);

  readonly turnActive = computed(() =>
    this.turns().some(
      (t) => t.status === 'QUEUED' || t.status === 'RUNNING' || t.status === 'WAITING_TOOL',
    ),
  );

  readonly voiceEnabled = computed(
    () => this.state.speechConfigured() && (this.state.voiceSettings()?.enabled ?? false),
  );

  readonly pendingApproval = this.state.pendingApproval;

  readonly reviewRequest = computed<ToolRequest | null>(() => {
    const receipt = this.activeReceipt();
    if (receipt) {
      const live = this.feed.toolHistory().find((t) => t.id === receipt.id);
      return live && toolProgress[live.status] >= toolProgress[receipt.status] ? live : receipt;
    }
    return this.pendingApproval();
  });

  constructor() {
    effect(() => {
      const len = this.turns().length;
      if (len !== this.lastTurnCount) {
        this.lastTurnCount = len;
        queueMicrotask(() => {
          const el = this.scrollViewport()?.nativeElement;
          if (el) el.scrollTop = el.scrollHeight;
        });
      }
    });

    // Always surface any waiting approval safely
    effect(() => {
      const pending = this.pendingApproval();
      if (pending && !this.seenApprovalIds.has(pending.id)) {
        this.seenApprovalIds.add(pending.id);
        this.openApproval(pending);
      }
    });
  }

  ngOnDestroy(): void {
    this.state.chatThinking.set(false);
    this.state.lastChatError.set(false);
  }

  selectConversation(id: string): void {
    if (!id || id === this.activeConversationId()) return;
    this.state.setActiveConversation(id);
    this.pendingConsentText.set(null);
    this.commandError.set('');
  }

  newConversation(): void {
    this.state.setActiveConversation(null);
    this.pendingConsentText.set(null);
    this.commandError.set('');
  }

  deleteConversation(): void {
    const id = this.activeConversationId();
    if (!id || this.managing() || !window.confirm('Xóa cuộc trò chuyện này và toàn bộ lịch sử?')) return;
    this.managing.set(true);
    this.chatApi
      .delete(id)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.managing.set(false)),
      )
      .subscribe({
        next: () => {
          this.state.conversations.update((prev) => prev.filter((c) => c.id !== id));
          this.state.setActiveConversation(this.conversations()[0]?.id ?? null);
        },
        error: (err: unknown) => this.commandError.set(requestError(err, 'Không thể xóa hội thoại.')),
      });
  }

  sendCommand(explicitConsent = false): void {
    const content = (
      explicitConsent && this.pendingConsentText() ? this.pendingConsentText()! : this.draft()
    ).trim();
    if (!this.modelReady() || !content || this.sending() || this.turnActive()) return;

    if (
      this.provider() !== 'mock' && !this.cloudConsents.always(this.provider()) &&
      (!explicitConsent || this.pendingConsentText() !== this.draft().trim())
    ) {
      this.pendingConsentText.set(this.draft().trim());
      this.commandError.set('');
      return;
    }

    const payload = {
      content,
      provider: this.provider(),
      model: this.model(),
      deviceId: this.state.selectedDeviceId() || null,
      cloudConsent: explicitConsent,
    };
    const fingerprint = JSON.stringify({ id: this.activeConversationId(), ...payload });
    const key = this.retry?.fingerprint === fingerprint ? this.retry.key : crypto.randomUUID();
    this.retry = { fingerprint, key };

    this.sending.set(true);
    this.state.voiceCancelled.set(false);
    this.commandError.set('');

    const existingId = this.activeConversationId();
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
          this.state.chatThinking.set(turn.status==='QUEUED'||turn.status==='RUNNING');
          this.state.lastChatError.set(false);
          this.state.lastChatErrorMessage.set('');
          this.state.latestTask.set(null);
          this.retry = undefined;
          if (this.draft().trim() === content) this.draft.set('');
          this.pendingConsentText.set(null);
          this.activeReceipt.set(null);
          this.state.dismissAmbientOutcome(null);
          this.state.turns.update((items) =>
            items.some((i) => i.id === turn.id) ? items : [...items, turn],
          );
          this.state.chatThinking.set(turn.status === 'QUEUED' || turn.status === 'RUNNING');
        },
        error: (err: unknown) => {
          this.state.chatThinking.set(this.turnActive());
          if (err instanceof HttpErrorResponse && err.status >= 400 && err.status < 500) {
            this.retry = undefined;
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

  cancelTurn(turn: Turn): void {
    this.chatApi
      .cancel(turn.id)
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: () => this.state.chatThinking.set(false),
        error: (err: unknown) => this.commandError.set(requestError(err, 'Không thể hủy lượt xử lý.')),
      });
  }

  currentTool(turn: Turn): ToolRequest | null {
    if (!turn.tool) return null;
    const live = this.feed.toolHistory().find((t) => t.id === turn.tool?.id);
    return live && toolProgress[live.status] >= toolProgress[turn.tool.status] ? live : turn.tool;
  }

  presented(text:string|null,turn:Turn):string{return searchPresentation(text,turn,this.taskForTurn(turn),this.currentTool(turn));}

  taskForTurn(turn: Turn) {
    const task = this.state.latestTask();
    return task && task.id === turn.id ? task : null;
  }

  openApproval(req: ToolRequest): void {
    this.decisionError.set('');
    this.activeReceipt.set(req);
    queueMicrotask(() => this.dialog()?.show());
  }

  decide(allow: boolean | 'trust'): void {
    const approval = this.reviewRequest()?.approval;
    if (!approval || this.deciding()) return;
    this.deciding.set(true);
    this.decisionError.set('');
    this.toolApi
      .decide(approval.id, allow)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.deciding.set(false)),
      )
      .subscribe({
        next: (req) => {
          this.activeReceipt.set(req);
          this.dialog()?.close();
        },
        error: (err: unknown) => this.decisionError.set(toolHttpError(err, toolsVi.saveDecision)),
      });
  }

  copyTurn(turn: Turn): void {
    const parts = [turn.reply, turn.toolResult].filter((p): p is string => Boolean(p));
    if (!parts.length) return;
    void navigator.clipboard?.writeText(parts.join('\n\n')).then(() => {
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
    this.voice.start();
  }
}
