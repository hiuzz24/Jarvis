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
import { RouterLink } from '@angular/router';
import { catchError, finalize, of, switchMap } from 'rxjs';

import { ToolArguments, ToolRequest, toolProgress } from '../../core/models/tool';
import { knownToolError, toolHttpError, toolName, toolsVi } from '../../core/models/tool-vi';
import { requestError } from '../../core/services/auth-service';
import { ChatModel, ChatService, Conversation, Provider, Turn } from '../../core/services/chat-service';
import { DeviceFeed } from '../../core/services/device-feed';
import { SpeechService } from '../../core/services/speech-service';
import { ToolService } from '../../core/services/tool-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { JarvisIcon } from '../../shared/icon';
import { MarkdownView } from '../../shared/markdown-view';
import { ParticleSphere } from '../../shared/particle-sphere';
import { ApprovalDialog } from '../tools/approval-dialog';
import { ConversationDrawer } from '../focus/conversation-drawer';
import { ExecutionDetailSheet } from '../focus/execution-detail-sheet';
import { QuickActionsPopover } from '../focus/quick-actions-popover';

export interface ConciseOutcome {
  readonly kind: 'turn' | 'tool';
  readonly id: string;
  readonly summary: string;
  readonly isLong: boolean;
  readonly hasError: boolean;
  readonly turn?: Turn;
  readonly tool?: ToolRequest;
}

@Component({
  selector: 'jarvis-dashboard',
  imports: [
    RouterLink,
    ApprovalDialog,
    ConversationDrawer,
    ExecutionDetailSheet,
    JarvisIcon,
    MarkdownView,
    ParticleSphere,
    QuickActionsPopover,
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
  private readonly commandInput = viewChild<ElementRef<HTMLTextAreaElement>>('commandField');
  private readonly quickBtn = viewChild<ElementRef<HTMLButtonElement>>('quickBtn');

  readonly feed = inject(DeviceFeed);
  readonly state = inject(WorkspaceState);

  readonly conversations = signal<Conversation[]>([]);
  readonly activeConversationId = signal<string | null>(null);
  readonly turns = signal<Turn[]>([]);
  readonly model = signal<ChatModel>('mock-fixed');
  readonly provider = computed<Provider>(() => (this.model() === 'mock-fixed' ? 'mock' : 'qwen'));

  readonly draft = signal('');
  readonly pendingConsentText = signal<string | null>(null);
  readonly sending = signal(false);
  readonly managing = signal(false);
  readonly commandError = signal('');
  readonly commandErrorHasToolLink = signal(false);
  readonly copiedTurnId = signal<string | null>(null);
  readonly replayingTurnId = signal<string | null>(null);
  readonly voiceBusy = signal(false);

  readonly quickActionsOpen = signal(false);
  readonly detailTool = signal<ToolRequest | null>(null);
  readonly expandedFullText = signal(false);
  readonly dismissedId = signal<string | null>(null);

  readonly activeReceipt = signal<ToolRequest | null>(null);
  readonly deciding = signal(false);
  readonly decisionError = signal('');

  private retry?: { fingerprint: string; key: string };
  private modelInitialized = false;
  private readonly seenApprovalIds = new Set<string>();

  readonly turnActive = computed(() =>
    this.turns().some(
      (t) => t.status === 'QUEUED' || t.status === 'RUNNING' || t.status === 'WAITING_TOOL',
    ),
  );

  readonly cancellableTurn = computed(() =>
    this.turns().some((t) => t.status === 'QUEUED' || t.status === 'RUNNING'),
  );

  readonly voiceEnabled = computed(
    () => this.state.speechConfigured() && (this.state.voiceSettings()?.enabled ?? false),
  );

  readonly focusTurn = computed<Turn | null>(() => {
    const id = this.state.focusTurnId();
    if (!id) return null;
    return this.turns().find((t) => t.id === id) ?? this.turns().at(-1) ?? null;
  });

  readonly focusTool = computed<ToolRequest | null>(() => {
    const receipt = this.activeReceipt();
    const id = this.state.focusToolId() ?? receipt?.id ?? this.focusTurn()?.tool?.id ?? null;
    if (!id) return null;
    const live = this.feed.toolHistory().find((t) => t.id === id);
    if (live && receipt && live.id === receipt.id) {
      return toolProgress[live.status] >= toolProgress[receipt.status] ? live : receipt;
    }
    return live ?? receipt ?? this.focusTurn()?.tool ?? null;
  });

  readonly pendingApproval = computed<ToolRequest | null>(() => {
    const focused = this.focusTool();
    if (focused?.status === 'PENDING_APPROVAL') return focused;
    return this.feed.toolHistory().find((t) => t.status === 'PENDING_APPROVAL') ?? null;
  });

  readonly reviewRequest = computed<ToolRequest | null>(() => {
    const receipt = this.activeReceipt();
    if (receipt) {
      const live = this.feed.toolHistory().find((t) => t.id === receipt.id);
      return live && toolProgress[live.status] >= toolProgress[receipt.status] ? live : receipt;
    }
    return this.pendingApproval();
  });

  readonly latestCompletedTurnId = computed(() => {
    const focus = this.focusTurn();
    if (focus && (focus.status === 'SUCCEEDED' || focus.status === 'FAILED')) return focus.id;
    const list = this.turns();
    for (let i = list.length - 1; i >= 0; i--) {
      if (list[i].status === 'SUCCEEDED' || list[i].status === 'FAILED') return list[i].id;
    }
    return null;
  });

  readonly conciseOutcome = computed<ConciseOutcome | null>(() => {
    const turn = this.focusTurn();
    const tool = this.focusTool();

    if (turn) {
      if (this.dismissedId() === turn.id) return null;
      if (turn.status === 'QUEUED' || turn.status === 'RUNNING') return null;

      const resolvedTool =
        tool && (turn.tool?.id === tool.id || !turn.tool) ? tool : turn.tool ?? null;

      if (turn.errorCode) {
        return {
          kind: 'turn',
          id: turn.id,
          summary: this.describeCode(turn.errorCode),
          isLong: false,
          hasError: true,
          turn,
          tool: resolvedTool ?? undefined,
        };
      }

      if (resolvedTool) {
        const text = this.summarizeTool(resolvedTool, turn.reply ?? turn.toolResult);
        return {
          kind: 'tool',
          id: turn.id,
          summary: text,
          isLong: text.length > 220,
          hasError: resolvedTool.status === 'FAILED' || resolvedTool.status === 'DENIED',
          turn,
          tool: resolvedTool,
        };
      }

      const raw = (turn.reply ?? turn.toolResult ?? '').trim();
      if (!raw) return null;
      return {
        kind: 'turn',
        id: turn.id,
        summary: raw,
        isLong: raw.length > 220 || raw.split('\n').length > 4,
        hasError: turn.status === 'FAILED',
        turn,
      };
    }

    if (tool && this.dismissedId() !== tool.id) {
      if (tool.status === 'QUEUED' || tool.status === 'RUNNING' || tool.status === 'PENDING_APPROVAL') {
        return null;
      }
      const text = this.summarizeTool(tool, null);
      return {
        kind: 'tool',
        id: tool.id,
        summary: text,
        isLong: text.length > 220,
        hasError: tool.status === 'FAILED' || tool.status === 'DENIED',
        tool,
      };
    }

    return null;
  });

  constructor() {
    effect(() => {
      const def = this.state.defaultModel() as ChatModel;
      const providers = this.state.providers();
      if (!this.modelInitialized && providers.some((p) => p.model === def)) {
        this.model.set(def);
        this.modelInitialized = true;
      }
    });

    effect((onCleanup) => {
      this.feed.chatChange();
      const sub = this.chatApi
        .conversations()
        .pipe(catchError(() => of([])))
        .subscribe((items) => {
          this.conversations.set(items);
          const current = this.activeConversationId();
          if (!current || !items.some((item) => item.id === current)) {
            this.activeConversationId.set(items[0]?.id ?? null);
          }
        });
      onCleanup(() => sub.unsubscribe());
    });

    effect((onCleanup) => {
      this.feed.chatChange();
      const convId = this.activeConversationId();
      if (!convId) {
        this.turns.set([]);
        this.state.chatThinking.set(false);
        return;
      }
      const sub = this.chatApi
        .messages(convId)
        .pipe(catchError(() => of(null)))
        .subscribe((list) => {
          if (!list) return;
          this.turns.set(list);
          this.state.chatThinking.set(
            list.some((t) => t.status === 'QUEUED' || t.status === 'RUNNING'),
          );
          const focusId = this.state.focusTurnId();
          const focused = focusId ? list.find((t) => t.id === focusId) : null;
          this.state.lastChatError.set(
            Boolean(focused && focused.status === 'FAILED' && focused.errorCode),
          );
        });
      onCleanup(() => sub.unsubscribe());
    });

    // Never hide a live PENDING_APPROVAL request behind closed drawers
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

  toggleQuickActions(open?: boolean): void {
    const next = open === undefined ? !this.quickActionsOpen() : open;
    this.quickActionsOpen.set(next);
    if (!next) queueMicrotask(() => this.quickBtn()?.nativeElement.focus());
  }

  selectConversation(id: string): void {
    if (!id || id === this.activeConversationId()) return;
    this.activeConversationId.set(id);
    this.turns.set([]);
    this.state.focusTurnId.set(null);
    this.pendingConsentText.set(null);
    this.commandError.set('');
  }

  createConversation(title: string): void {
    if (!title.trim() || this.managing()) return;
    this.managing.set(true);
    this.chatApi
      .create(title.trim())
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.managing.set(false)),
      )
      .subscribe({
        next: (conv) => {
          this.conversations.update((prev) => [conv, ...prev]);
          this.activeConversationId.set(conv.id);
          this.turns.set([]);
          this.state.focusTurnId.set(null);
        },
        error: (err: unknown) => this.commandError.set(requestError(err, 'Không thể tạo hội thoại mới.')),
      });
  }

  deleteConversation(): void {
    const id = this.activeConversationId();
    if (!id || this.managing() || !window.confirm('Xóa hội thoại này và toàn bộ tin nhắn?')) return;
    this.managing.set(true);
    this.chatApi
      .delete(id)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.managing.set(false)),
      )
      .subscribe({
        next: () => {
          this.conversations.update((prev) => prev.filter((item) => item.id !== id));
          this.activeConversationId.set(this.conversations()[0]?.id ?? null);
          this.turns.set([]);
          this.state.focusTurnId.set(null);
        },
        error: (err: unknown) => this.commandError.set(requestError(err, 'Không thể xóa hội thoại.')),
      });
  }

  setModel(value: string): void {
    if (value === 'mock-fixed' || value === 'qwen-plus-character' || value === 'qwen-flash-character') {
      this.model.set(value);
      this.pendingConsentText.set(null);
    }
  }

  onEnter(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      if (!event.repeat) this.sendCommand();
    }
  }

  applyQuickPrompt(text: string): void {
    this.draft.set(text);
    this.pendingConsentText.set(null);
    queueMicrotask(() => this.commandInput()?.nativeElement.focus());
  }

  sendCommand(explicitConsent = false): void {
    const content = (explicitConsent && this.pendingConsentText() ? this.pendingConsentText()! : this.draft()).trim();
    if (!content || this.sending() || this.turnActive()) return;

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
    this.state.chatThinking.set(true);
    this.commandError.set('');
    this.commandErrorHasToolLink.set(false);
    this.expandedFullText.set(false);
    this.dismissedId.set(null);
    this.activeReceipt.set(null);
    this.state.focusToolId.set(null);
    this.state.focusTurnId.set(null);

    const existingId = this.activeConversationId();
    const targetConv$ = existingId
      ? of(existingId)
      : this.chatApi.create('Phiên làm việc chính').pipe(
          switchMap((c) => {
            this.conversations.update((prev) => [c, ...prev]);
            this.activeConversationId.set(c.id);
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
          this.retry = undefined;
          if (this.draft().trim() === content) this.draft.set('');
          this.pendingConsentText.set(null);
          this.activeReceipt.set(null);
          this.state.focusToolId.set(null);
          this.state.focusTurnId.set(turn.id);
          this.turns.update((items) =>
            items.some((i) => i.id === turn.id) ? items : [...items, turn],
          );
          if (turn.status === 'QUEUED' || turn.status === 'RUNNING') {
            this.state.chatThinking.set(true);
          } else {
            this.state.chatThinking.set(this.turnActive());
          }
        },
        error: (err: unknown) => {
          this.state.chatThinking.set(this.turnActive());
          if (err instanceof HttpErrorResponse && err.status === 400 && /Confirm sending conversation text to Qwen/i.test(JSON.stringify(err.error))) {
            this.retry = undefined;
            this.pendingConsentText.set(content);
            return;
          }
          if (err instanceof HttpErrorResponse && err.status >= 400 && err.status < 500) {
            this.retry = undefined;
          }
          this.commandError.set(requestError(err, 'Không thể gửi yêu cầu tới NEXA.'));
        },
      });
  }

  confirmCloudConsent(): void {
    this.sendCommand(true);
  }

  cancelCloudConsent(): void {
    this.pendingConsentText.set(null);
    queueMicrotask(() => this.commandInput()?.nativeElement.focus());
  }

  cancelActiveTurn(): void {
    const active = this.turns().find((t) => t.status === 'QUEUED' || t.status === 'RUNNING');
    if (active) this.cancelTurn(active);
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

  measureSystem(): void {
    const deviceId = this.state.selectedDeviceId();
    if (!deviceId || this.sending()) return;
    this.sending.set(true);
    this.commandError.set('');
    this.commandErrorHasToolLink.set(false);
    this.dismissedId.set(null);
    const args: ToolArguments = {};
    this.toolApi
      .request(deviceId, 'get_system_metrics', args, crypto.randomUUID())
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.sending.set(false)),
      )
      .subscribe({
        next: (req) => {
          this.state.focusTurnId.set(null);
          this.state.focusToolId.set(req.id);
          this.activeReceipt.set(req);
          if (req.status === 'PENDING_APPROVAL') {
            this.seenApprovalIds.add(req.id);
            this.openApproval(req);
          }
        },
        error: (err: unknown) => {
          this.commandError.set(toolHttpError(err, toolsVi.createRequest));
          if (err instanceof HttpErrorResponse && err.status === 403) {
            this.commandErrorHasToolLink.set(true);
          }
        },
      });
  }

  openApproval(req: ToolRequest): void {
    this.decisionError.set('');
    this.activeReceipt.set(req);
    queueMicrotask(() => this.dialog()?.show());
  }

  decide(allow: boolean): void {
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

  replaySpeech(turn?: Turn): void {
    const target = turn ?? this.focusTurn() ?? undefined;
    const targetId = target?.id ?? this.latestCompletedTurnId();
    const devId = target?.tool?.deviceId ?? this.state.selectedDeviceId();
    if (!devId || !targetId || this.replayingTurnId()) return;
    this.replayingTurnId.set(targetId);
    this.commandError.set('');
    this.speechApi
      .replay(devId, targetId)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.replayingTurnId.set(null)),
      )
      .subscribe({
        error: (err: unknown) =>
          this.commandError.set(requestError(err, 'Không thể phát lại giọng nói lúc này.')),
      });
  }

  stopSpeech(): void {
    const devId = this.state.selectedDeviceId();
    if (!devId || this.voiceBusy()) return;
    this.voiceBusy.set(true);
    this.speechApi
      .stop(devId)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.voiceBusy.set(false)),
      )
      .subscribe({
        error: (err: unknown) => this.commandError.set(requestError(err, 'Không thể dừng giọng nói.')),
      });
  }

  dismissOutcome(id: string): void {
    this.dismissedId.set(id);
    this.expandedFullText.set(false);
  }

  openDetail(tool: ToolRequest): void {
    this.detailTool.set(tool);
  }

  closeDetail(): void {
    this.detailTool.set(null);
  }

  private summarizeTool(tool: ToolRequest, fallbackReply: string | null): string {
    if (tool.status === 'DENIED') return `Đã từ chối thao tác ${toolName(tool).toLowerCase()}.`;
    if (tool.status === 'FAILED') {
      return tool.errorCode ? knownToolError(tool.errorCode) ?? `Lỗi: ${tool.errorCode}` : `Không thể thực hiện ${toolName(tool).toLowerCase()}.`;
    }
    if (tool.status === 'PENDING_APPROVAL') return `Đang chờ xác nhận: ${toolName(tool)}`;
    if (tool.status === 'RUNNING' || tool.status === 'QUEUED') return `Đang thực hiện ${toolName(tool).toLowerCase()}...`;

    const out = tool.execution?.output;
    if (tool.application?.name) return `Đã mở ${tool.application.name}`;
    if (tool.toolCode === 'get_system_metrics' && out) {
      const cpu = Number(out['cpuPercent'] ?? 0).toFixed(1);
      const ramPct = Number(out['usedPercent'] ?? 0).toFixed(1);
      const usedGb = (Number(out['usedBytes'] ?? 0) / (1024 ** 3)).toFixed(1);
      const totalGb = (Number(out['totalBytes'] ?? 0) / (1024 ** 3)).toFixed(1);
      return `CPU ${cpu}% · RAM ${ramPct}% (${usedGb} / ${totalGb} GB)`;
    }
    if (tool.toolCode === 'get_disk_information' && out) {
      const drive = String(out['drive'] ?? 'C');
      const freeGb = (Number(out['usableBytes'] ?? 0) / (1024 ** 3)).toFixed(1);
      const totalGb = (Number(out['totalBytes'] ?? 0) / (1024 ** 3)).toFixed(1);
      return `Ổ ${drive}: còn trống ${freeGb} / ${totalGb} GB`;
    }
    if ((tool.toolCode === 'browser_open_url' || tool.toolCode === 'browser_open_tab') && typeof tool.arguments?.['url'] === 'string') {
      try {
        const host = new URL(
          tool.arguments['url'].startsWith('http') ? tool.arguments['url'] : `https://${tool.arguments['url']}`,
        ).hostname.replace(/^www\./, '');
        return `Đã mở ${host}`;
      } catch {
        return 'Đã mở trang web';
      }
    }
    if (tool.toolCode === 'set_system_volume' && tool.arguments?.['percent'] !== undefined) {
      return `Đã đặt âm lượng ${tool.arguments['percent']}%`;
    }
    if (fallbackReply?.trim()) return fallbackReply.trim();
    return `Đã hoàn tất: ${toolName(tool)}`;
  }

  describeCode(code: string): string {
    return knownToolError(code) ?? 'Không thể hoàn tất yêu cầu (' + code + ').';
  }
}
