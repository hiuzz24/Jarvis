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
import { ActivatedRoute, Router } from '@angular/router';
import { finalize } from 'rxjs';

import { ToolRequest, toolProgress } from '../../core/models/tool';
import { knownToolError, toolHttpError, toolLabels, toolName, toolsVi } from '../../core/models/tool-vi';
import { requestError } from '../../core/services/auth-service';
import { ChatModel, ChatService, Conversation, Provider, ProviderStatus, SendMessage, Turn } from '../../core/services/chat-service';
import { DeviceFeed } from '../../core/services/device-feed';
import { SpeechService } from '../../core/services/speech-service';
import { ToolService } from '../../core/services/tool-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { EmptyState } from '../../shared/empty-state';
import { ExecutionCard } from '../../shared/execution-card';
import { JarvisIcon } from '../../shared/icon';
import { MarkdownView } from '../../shared/markdown-view';
import { ParticleSphere } from '../../shared/particle-sphere';
import { VoiceControls } from '../settings/voice-controls';
import { ApprovalDialog } from '../tools/approval-dialog';

const errors: Record<string, string> = {
  PROVIDER_UNAVAILABLE: 'Qwen Cloud hiện không khả dụng. Kiểm tra cấu hình Server hoặc chọn Mock.',
  PROVIDER_TIMEOUT: 'Nhà cung cấp AI phản hồi quá thời gian chờ.',
  PROVIDER_AUTH: 'Nhà cung cấp Cloud từ chối xác thực. Kiểm tra khóa API trên Server.',
  PROVIDER_QUOTA: 'Đã hết hạn mức Qwen Cloud.',
  PROVIDER_RATE_LIMIT: 'Qwen Cloud đang giới hạn tốc độ yêu cầu. Thử lại sau.',
  CLOUD_RATE_LIMIT: 'Đã đạt giới hạn tốc độ gọi Cloud trên NEXA. Thử lại sau ít phút.',
  CLOUD_TOKEN_BUDGET: 'Đã đạt ngân sách token Cloud trong ngày của NEXA.',
  SENSITIVE_CONTENT: 'Yêu cầu Cloud bị chặn vì hội thoại chứa mẫu thông tin nhạy cảm.',
  CLOUD_CONSENT_REQUIRED: 'Hãy đồng ý gửi nội dung trước khi dùng Qwen cho câu hỏi này.',
  PROVIDER_TOOL_LIMIT: 'Nhà cung cấp trả về quá nhiều đề xuất công cụ.',
  PROVIDER_RESPONSE_INVALID: 'Nhà cung cấp trả về dữ liệu không hợp lệ.',
};

@Component({
  selector: 'jarvis-chat',
  imports: [ApprovalDialog, EmptyState, ExecutionCard, JarvisIcon, MarkdownView, ParticleSphere, VoiceControls],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './chat.html',
  styleUrl: './chat.scss',
})
export class Chat implements OnDestroy {
  private readonly api = inject(ChatService);
  private readonly tools = inject(ToolService);
  private readonly speech = inject(SpeechService);
  private readonly destroy = inject(DestroyRef);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly dialog = viewChild(ApprovalDialog);
  private readonly scrollContainer = viewChild<ElementRef<HTMLElement>>('messagesBox');

  private readonly refresh = signal(0);
  private readonly reviewing = signal<string | null>(null);
  private retry?: { conversation: string; fingerprint: string; key: string };
  private stickToBottom = true;
  private lastTurnCount = 0;

  readonly feed = inject(DeviceFeed);
  readonly state = inject(WorkspaceState);
  readonly labels = toolLabels;
  readonly toolUi = toolsVi;
  readonly toolName = toolName;

  readonly conversations = signal<Conversation[]>([]);
  readonly selected = signal<string | null>(this.route.snapshot.queryParamMap.get('conversation'));
  readonly selectedConversation = computed(() =>
    this.conversations().find((item) => item.id === this.selected()),
  );
  readonly turns = signal<Turn[]>([]);
  readonly providers = signal<ProviderStatus[]>([]);
  readonly model = signal<ChatModel>('mock-fixed');
  readonly provider = computed<Provider>(() => (this.model() === 'mock-fixed' ? 'mock' : 'qwen'));
  readonly providerStatus = computed(() => this.providers().find((item) => item.model === this.model()));

  readonly consent = signal(false);
  readonly draft = signal('');
  readonly title = signal('');
  readonly showNewConv = signal(false);
  readonly copiedTurnId = signal<string | null>(null);
  readonly replayingTurnId = signal<string | null>(null);

  readonly devices = this.state.devices;
  readonly deviceId = this.state.selectedDeviceId;

  readonly sending = signal(false);
  readonly managing = signal(false);
  readonly deciding = signal(false);
  readonly error = signal('');
  readonly loadError = signal('');
  readonly approvalError = signal('');

  readonly active = computed(() =>
    this.turns().some(
      (turn) => turn.status === 'QUEUED' || turn.status === 'RUNNING' || turn.status === 'WAITING_TOOL',
    ),
  );

  readonly latestCompletedTurnId = computed(() => {
    const list = this.turns();
    for (let i = list.length - 1; i >= 0; i--) {
      if (list[i].status === 'SUCCEEDED' || list[i].status === 'FAILED') {
        return list[i].id;
      }
    }
    return null;
  });

  readonly reviewTool = computed(() => {
    const turn = this.turns().find((item) => item.id === this.reviewing());
    return turn ? this.currentTool(turn) : null;
  });

  constructor() {
    effect((cleanup) => {
      this.feed.chatChange();
      this.refresh();
      const request = this.api.conversations().subscribe({
        next: (items) => {
          this.conversations.set(items);
          if (!items.some((item) => item.id === this.selected())) {
            this.select(items[0]?.id ?? null);
          }
        },
        error: (error: unknown) => this.loadError.set(requestError(error, 'Không thể tải danh sách hội thoại.')),
      });
      cleanup(() => request.unsubscribe());
    });

    effect((cleanup) => {
      this.feed.chatChange();
      this.refresh();
      const id = this.selected();
      if (!id) return;
      const request = this.api.messages(id).subscribe({
        next: (turns) => {
          this.turns.set(turns);
          this.loadError.set('');
          this.state.chatThinking.set(
            turns.some((t) => t.status === 'QUEUED' || t.status === 'RUNNING'),
          );
          const latest = turns[turns.length - 1];
          this.state.lastChatError.set(Boolean(latest && latest.status === 'FAILED' && latest.errorCode));
          if (turns.length !== this.lastTurnCount) {
            this.lastTurnCount = turns.length;
            if (this.stickToBottom) {
              this.scrollToBottom();
            }
          }
        },
        error: (error: unknown) => this.loadError.set(requestError(error, 'Không thể tải tin nhắn.')),
      });
      cleanup(() => request.unsubscribe());
    });

    let initialized = false;
    effect((cleanup) => {
      this.feed.chatChange();
      this.refresh();
      const request = this.api.providers().subscribe({
        next: ({ defaultModel, providers }) => {
          this.providers.set(providers);
          if (!initialized && providers.some((item) => item.model === defaultModel)) {
            this.model.set(defaultModel);
          }
          initialized = true;
        },
        error: (error: unknown) => this.error.set(requestError(error, 'Không thể tải cấu hình mô hình AI.')),
      });
      cleanup(() => request.unsubscribe());
    });
  }

  ngOnDestroy(): void {
    this.state.chatThinking.set(false);
    this.state.lastChatError.set(false);
  }

  onMessagesScroll(): void {
    const el = this.scrollContainer()?.nativeElement;
    if (!el) return;
    const distance = el.scrollHeight - el.scrollTop - el.clientHeight;
    this.stickToBottom = distance < 120;
  }

  private scrollToBottom(): void {
    queueMicrotask(() => {
      const el = this.scrollContainer()?.nativeElement;
      if (el) {
        el.scrollTop = el.scrollHeight;
      }
    });
  }

  select(id: string | null): void {
    if (id === this.selected()) return;
    this.selected.set(id);
    this.turns.set([]);
    this.lastTurnCount = 0;
    this.stickToBottom = true;
    this.draft.set('');
    this.consent.set(false);
    this.error.set('');
    this.loadError.set('');
    this.reviewing.set(null);
    this.dialog()?.close();
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { conversation: id },
      replaceUrl: true,
    });
  }

  setModel(value: string): void {
    if (value === 'mock-fixed' || value === 'qwen-plus-character' || value === 'qwen-flash-character') {
      this.model.set(value);
      this.consent.set(false);
    }
  }

  create(): void {
    const title = this.title().trim();
    if (!title || this.managing()) return;
    this.managing.set(true);
    this.error.set('');
    this.api
      .create(title)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.managing.set(false)),
      )
      .subscribe({
        next: (conversation) => {
          this.conversations.update((items) => [conversation, ...items]);
          this.select(conversation.id);
          this.title.set('');
          this.showNewConv.set(false);
          this.reload();
        },
        error: (error: unknown) => this.error.set(requestError(error, 'Không thể tạo hội thoại mới.')),
      });
  }

  delete(): void {
    const id = this.selected();
    if (!id || this.managing() || !window.confirm('Xóa hội thoại này và toàn bộ tin nhắn?')) return;
    this.managing.set(true);
    this.error.set('');
    this.api
      .delete(id)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.managing.set(false)),
      )
      .subscribe({
        next: () => {
          this.conversations.update((items) => items.filter((item) => item.id !== id));
          if (this.selected() === id) this.select(this.conversations()[0]?.id ?? null);
          this.reload();
        },
        error: (error: unknown) => this.error.set(requestError(error, 'Không thể xóa hội thoại.')),
      });
  }

  send(): void {
    const id = this.selected();
    const content = this.draft().trim();
    if (!id || !content || this.active() || this.sending()) return;
    const input: SendMessage = {
      content,
      provider: this.provider(),
      model: this.model(),
      deviceId: this.deviceId() || null,
      cloudConsent: this.provider() === 'qwen' && this.consent(),
    };
    const fingerprint = JSON.stringify(input);
    const key =
      this.retry?.conversation === id && this.retry.fingerprint === fingerprint
        ? this.retry.key
        : crypto.randomUUID();
    this.retry = { conversation: id, fingerprint, key };
    this.error.set('');
    this.sending.set(true);
    this.stickToBottom = true;
    this.api
      .send(id, input, key)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.sending.set(false)),
      )
      .subscribe({
        next: (turn) => {
          this.retry = undefined;
          if (this.selected() === id) {
            this.turns.update((items) =>
              items.some((item) => item.id === turn.id) ? items : [...items, turn],
            );
            this.draft.set('');
            this.consent.set(false);
            this.scrollToBottom();
          }
          this.reload();
        },
        error: (error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status >= 400 && error.status < 500) {
            this.retry = undefined;
          }
          if (this.selected() === id) {
            this.error.set(requestError(error, 'Không thể gửi tin nhắn.'));
          }
        },
      });
  }

  applyPrompt(prompt: string): void {
    this.draft.set(prompt);
  }

  enter(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      if (!event.repeat) this.send();
    }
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

  replay(turn: Turn): void {
    const targetDevice = turn.tool?.deviceId ?? this.deviceId();
    if (!targetDevice || this.replayingTurnId()) return;
    this.replayingTurnId.set(turn.id);
    this.error.set('');
    this.speech
      .replay(targetDevice, turn.id)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.replayingTurnId.set(null)),
      )
      .subscribe({
        error: (error: unknown) =>
          this.error.set(
            requestError(
              error,
              'Không còn âm thanh đã tạo. Voice cần được bật và phản hồi còn trong bộ nhớ đệm.',
            ),
          ),
      });
  }

  cancel(turn: Turn): void {
    this.api
      .cancel(turn.id)
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: () => this.reload(),
        error: (error: unknown) => this.error.set(requestError(error, 'Không thể hủy lượt này.')),
      });
  }

  currentTool(turn: Turn): ToolRequest | null {
    if (turn.tool === null) return null;
    const current = this.feed.toolHistory().find((item) => item.id === turn.tool?.id);
    return current && toolProgress[current.status] >= toolProgress[turn.tool.status] ? current : turn.tool;
  }

  review(turn: Turn): void {
    this.reviewing.set(turn.id);
    this.approvalError.set('');
    this.dialog()?.show();
  }

  decide(allow: boolean): void {
    const approval = this.reviewTool()?.approval;
    if (!approval || this.deciding()) return;
    this.deciding.set(true);
    this.approvalError.set('');
    this.tools
      .decide(approval.id, allow)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.deciding.set(false)),
      )
      .subscribe({
        next: () => {
          this.dialog()?.close();
          this.reload();
        },
        error: (error: unknown) => this.approvalError.set(toolHttpError(error, this.toolUi.saveDecision)),
      });
  }

  describe(code: string): string {
    return knownToolError(code) ?? errors[code] ?? 'Không thể hoàn tất lượt xử lý. Mã lỗi: ' + code;
  }

  private reload(): void {
    this.refresh.update((value) => value + 1);
  }
}
