import {
  ChangeDetectionStrategy,
  Component,
  effect,
  ElementRef,
  HostListener,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';

import { ToolRequest, toolProgress } from '../../core/models/tool';
import { knownToolError } from '../../core/models/tool-vi';
import { ChatModel, Conversation, Turn } from '../../core/services/chat-service';
import { DeviceFeed } from '../../core/services/device-feed';
import { EmptyState } from '../../shared/empty-state';
import { ExecutionCard } from '../../shared/execution-card';
import { JarvisIcon } from '../../shared/icon';
import { MarkdownView } from '../../shared/markdown-view';

@Component({
  selector: 'jarvis-conversation-drawer',
  imports: [RouterLink, EmptyState, ExecutionCard, JarvisIcon, MarkdownView],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (open()) {
      <aside class="conv-drawer" aria-label="Hội thoại với NEXA">
        <header class="drawer-head">
          <div class="drawer-title-bar">
            <h2>Hội thoại</h2>
            <div class="drawer-head-actions">
              <a routerLink="/chat" [queryParams]="selectedId() ? { conversation: selectedId() } : null" class="expand-link" title="Mở toàn trang">
                <jarvis-icon name="expand" [size]="14" />
              </a>
              <button
                #closeBtn
                type="button"
                class="drawer-close"
                (click)="close.emit()"
                aria-label="Đóng bảng hội thoại">
                <jarvis-icon name="x" [size]="17" />
              </button>
            </div>
          </div>

          <div class="drawer-controls">
            <label class="sr-only" for="drawer-conv-select">Chọn hội thoại</label>
            <select
              id="drawer-conv-select"
              class="j-select conv-pick"
              #convSel
              [value]="selectedId() ?? ''"
              (change)="selectConversation.emit(convSel.value)"
              [disabled]="!conversations().length">
              @if (!conversations().length) {
                <option value="">Chưa có hội thoại</option>
              }
              @for (item of conversations(); track item.id) {
                <option [value]="item.id">{{ item.title }}</option>
              }
            </select>

            <button
              type="button"
              class="j-btn secondary sm"
              (click)="showCreate.set(!showCreate())"
              title="Tạo hội thoại mới">
              <jarvis-icon name="plus" [size]="14" />
              <span>Mới</span>
            </button>

            @if (selectedId()) {
              <button
                type="button"
                class="trash-btn"
                (click)="deleteConversation.emit()"
                [disabled]="managing()"
                aria-label="Xóa hội thoại">
                <jarvis-icon name="trash" [size]="14" />
              </button>
            }
          </div>

          @if (showCreate()) {
            <form class="create-row" (submit)="$event.preventDefault(); submitCreate()">
              <label class="sr-only" for="drawer-new-title">Tên hội thoại mới</label>
              <input
                id="drawer-new-title"
                class="j-input"
                maxlength="100"
                #titleInput
                [value]="newTitle()"
                (input)="newTitle.set(titleInput.value)"
                placeholder="Tên hội thoại mới…">
              <button type="submit" class="j-btn sm" [disabled]="!newTitle().trim() || managing()">Tạo</button>
            </form>
          }

          <div class="model-row">
            <label class="model-label" for="drawer-model-select">Mô hình</label>
            <select
              id="drawer-model-select"
              class="j-select model-pick"
              #modPick
              [value]="model()"
              (change)="changeModel.emit(modPick.value)">
              <option value="mock-fixed">Mock (Local)</option>
              <option value="qwen-plus-character">Qwen Plus</option>
              <option value="qwen-flash-character">Qwen Flash</option>
            </select>
          </div>
        </header>

        <div class="drawer-scroll" #scrollBox aria-live="polite">
          @for (turn of turns(); track turn.id) {
            <article class="d-turn" [attr.data-status]="turn.status">
              <div class="d-user">
                <div class="d-user-bubble">{{ turn.input }}</div>
              </div>

              <div class="d-assistant">
                <div class="d-assistant-meta">
                  <span>NEXA</span>
                  <div class="d-actions">
                    @if (turn.reply || turn.toolResult) {
                      <button type="button" class="d-mini-btn" (click)="copyTurn.emit(turn)">
                        <jarvis-icon [name]="copiedTurnId() === turn.id ? 'check' : 'copy'" [size]="12" />
                        <span>{{ copiedTurnId() === turn.id ? 'Đã chép' : 'Sao chép' }}</span>
                      </button>
                    }
                    @if ((turn.status === 'SUCCEEDED' || turn.status === 'FAILED') && voiceEnabled()) {
                      <button
                        type="button"
                        class="d-mini-btn"
                        (click)="replayTurn.emit(turn)"
                        [disabled]="replayingTurnId() === turn.id">
                        <jarvis-icon name="speaker" [size]="12" />
                        <span>Nghe lại</span>
                      </button>
                    }
                  </div>
                </div>

                @if (turn.status === 'QUEUED' || turn.status === 'RUNNING') {
                  <div class="d-thinking">
                    <span>Đang suy nghĩ...</span>
                    <button type="button" class="d-mini-btn" (click)="cancelTurn.emit(turn)">Hủy</button>
                  </div>
                }

                @if (turn.reply) {
                  <div class="d-reply">
                    <jarvis-markdown [content]="turn.reply" />
                  </div>
                }

                @if (liveTool(turn); as tool) {
                  <jarvis-execution-card [request]="tool" (review)="inspectTool.emit(tool)" />
                }

                @if (turn.toolResult) {
                  <div class="d-tool-result">
                    <jarvis-markdown [content]="turn.toolResult" />
                  </div>
                }

                @if (turn.errorCode; as code) {
                  <p class="d-error" role="alert">{{ describeError(code) }}</p>
                }
              </div>
            </article>
          } @empty {
            <div class="d-empty">
              <jarvis-empty-state
                icon="chat"
                title="Chưa có tin nhắn"
                description="Gửi câu hỏi hoặc lệnh ở khung nhập bên dưới để bắt đầu." />
            </div>
          }
        </div>
      </aside>
    }
  `,
  styles: `
    .conv-drawer {
      width: 420px;
      max-width: 92vw;
      height: 100%;
      display: flex;
      flex-direction: column;
      border-left: 1px solid rgba(148, 163, 184, 0.12);
      background: rgba(10, 15, 27, 0.94);
    }

    @media (max-width: 1023px) {
      .conv-drawer {
        position: fixed;
        top: 56px;
        right: 0;
        bottom: 0;
        z-index: 34;
        box-shadow: -16px 0 42px rgba(0, 0, 0, 0.55);
      }
    }

    .drawer-head {
      display: grid;
      gap: 0.65rem;
      padding: 0.9rem 1rem 0.8rem;
      border-bottom: 1px solid rgba(148, 163, 184, 0.09);
    }

    .drawer-title-bar {
      display: flex;
      align-items: center;
      justify-content: space-between;
    }

    .drawer-title-bar h2 {
      margin: 0;
      font-size: var(--text-base);
      font-weight: 650;
      color: var(--text-primary);
    }

    .drawer-head-actions {
      display: flex;
      align-items: center;
      gap: 0.35rem;
    }

    .expand-link,
    .drawer-close {
      width: 30px;
      height: 30px;
      display: grid;
      place-items: center;
      border-radius: var(--radius-sm);
      border: 1px solid transparent;
      background: transparent;
      color: var(--text-secondary);
      text-decoration: none;
      cursor: pointer;
    }

    .expand-link:hover,
    .drawer-close:hover {
      background: var(--surface-2);
      color: var(--text-primary);
    }

    .drawer-controls {
      display: flex;
      align-items: center;
      gap: 0.4rem;
    }

    .conv-pick {
      flex: 1;
      min-width: 0;
      padding: 0.34rem 0.55rem;
      font-size: var(--text-xs);
    }

    .trash-btn {
      width: 30px;
      height: 30px;
      display: grid;
      place-items: center;
      border-radius: var(--radius-sm);
      border: 1px solid rgba(248, 113, 113, 0.25);
      background: rgba(248, 113, 113, 0.08);
      color: #fca5a5;
      cursor: pointer;
    }

    .create-row {
      display: flex;
      gap: 0.4rem;
    }

    .create-row .j-input {
      flex: 1;
      padding: 0.34rem 0.6rem;
      font-size: var(--text-xs);
    }

    .model-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.6rem;
      font-size: var(--text-xs);
    }

    .model-label {
      color: var(--text-muted);
    }

    .model-pick {
      padding: 0.24rem 0.5rem;
      font-size: 0.74rem;
    }

    .drawer-scroll {
      flex: 1;
      min-height: 0;
      overflow-y: auto;
      padding: 1rem;
      display: grid;
      gap: 1rem;
      align-content: start;
    }

    .d-turn {
      display: grid;
      gap: 0.55rem;
    }

    .d-user {
      display: flex;
      justify-content: flex-end;
    }

    .d-user-bubble {
      max-width: 85%;
      padding: 0.58rem 0.85rem;
      border-radius: 14px 14px 4px 14px;
      background: rgba(56, 189, 248, 0.14);
      border: 1px solid rgba(56, 189, 248, 0.24);
      color: var(--text-primary);
      font-size: var(--text-sm);
      white-space: pre-wrap;
      overflow-wrap: anywhere;
    }

    .d-assistant {
      display: grid;
      gap: 0.45rem;
    }

    .d-assistant-meta {
      display: flex;
      align-items: center;
      justify-content: space-between;
      font-size: 0.72rem;
      color: var(--text-muted);
    }

    .d-actions {
      display: flex;
      gap: 0.35rem;
    }

    .d-mini-btn {
      display: inline-flex;
      align-items: center;
      gap: 0.25rem;
      padding: 0.18rem 0.45rem;
      border-radius: var(--radius-sm);
      border: 1px solid var(--border-subtle);
      background: transparent;
      color: var(--text-secondary);
      font: inherit;
      font-size: 0.7rem;
      cursor: pointer;
    }

    .d-mini-btn:hover:not(:disabled) {
      color: var(--text-primary);
      border-color: var(--border-default);
    }

    .d-reply {
      padding: 0.68rem 0.85rem;
      border-radius: 4px 14px 14px 14px;
      background: rgba(18, 27, 45, 0.72);
      border: 1px solid rgba(148, 163, 184, 0.1);
      font-size: var(--text-sm);
      line-height: 1.55;
    }

    .d-tool-result {
      padding: 0.55rem 0.75rem;
      border-radius: var(--radius-md);
      background: rgba(52, 211, 153, 0.06);
      border: 1px solid rgba(52, 211, 153, 0.22);
      font-size: var(--text-xs);
    }

    .d-thinking {
      display: flex;
      align-items: center;
      justify-content: space-between;
      font-size: var(--text-xs);
      color: var(--accent-primary);
    }

    .d-error {
      margin: 0;
      font-size: var(--text-xs);
      color: #fca5a5;
    }

    .d-empty {
      padding-top: 2.5rem;
    }

    .sr-only {
      position: absolute;
      width: 1px;
      height: 1px;
      padding: 0;
      margin: -1px;
      overflow: hidden;
      clip: rect(0, 0, 0, 0);
      border: 0;
    }
  `,
})
export class ConversationDrawer {
  private readonly feed = inject(DeviceFeed);

  readonly open = input(false);
  readonly conversations = input<readonly Conversation[]>([]);
  readonly selectedId = input<string | null>(null);
  readonly turns = input<readonly Turn[]>([]);
  readonly model = input<ChatModel>('mock-fixed');
  readonly managing = input(false);
  readonly voiceEnabled = input(false);
  readonly copiedTurnId = input<string | null>(null);
  readonly replayingTurnId = input<string | null>(null);

  readonly close = output<void>();
  readonly selectConversation = output<string>();
  readonly createConversation = output<string>();
  readonly deleteConversation = output<void>();
  readonly changeModel = output<string>();
  readonly copyTurn = output<Turn>();
  readonly replayTurn = output<Turn>();
  readonly cancelTurn = output<Turn>();
  readonly inspectTool = output<ToolRequest>();

  readonly showCreate = signal(false);
  readonly newTitle = signal('');
  private readonly scrollBox = viewChild<ElementRef<HTMLElement>>('scrollBox');
  private readonly closeBtn = viewChild<ElementRef<HTMLButtonElement>>('closeBtn');
  private lastLength = 0;

  constructor() {
    effect(() => {
      if (this.open()) {
        queueMicrotask(() => {
          const box = this.scrollBox()?.nativeElement;
          if (box) box.scrollTop = box.scrollHeight;
          this.closeBtn()?.nativeElement.focus();
        });
      }
    });

    effect(() => {
      const len = this.turns().length;
      if (this.open() && len !== this.lastLength) {
        this.lastLength = len;
        queueMicrotask(() => {
          const box = this.scrollBox()?.nativeElement;
          if (box) box.scrollTop = box.scrollHeight;
        });
      }
    });
  }

  submitCreate(): void {
    const title = this.newTitle().trim();
    if (!title || this.managing()) return;
    this.createConversation.emit(title);
    this.newTitle.set('');
    this.showCreate.set(false);
  }

  liveTool(turn: Turn): ToolRequest | null {
    if (!turn.tool) return null;
    const match = this.feed.toolHistory().find((item) => item.id === turn.tool?.id);
    return match && toolProgress[match.status] >= toolProgress[turn.tool.status] ? match : turn.tool;
  }

  describeError(code: string): string {
    return knownToolError(code) ?? 'Không thể hoàn tất lượt xử lý (' + code + ').';
  }

  @HostListener('document:keydown.escape')
  onEscape(): void {
    if (this.open()) this.close.emit();
  }
}
