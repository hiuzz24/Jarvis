import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';

import { Conversation } from '../../core/services/chat-service';
import { JarvisIcon } from '../../shared/icon';
import { NexaDrawerComponent } from '../../shared/ui/nexa-drawer';

@Component({
  selector: 'jarvis-conversation-drawer',
  imports: [DatePipe, JarvisIcon, NexaDrawerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <nexa-drawer [open]="open()" title="Lịch sử" (close)="close.emit()">
      <div class="history-wrap">
        <div class="search-box">
          <label class="sr-only" for="history-search-input">Tìm kiếm hội thoại</label>
          <input
            #q
            id="history-search-input"
            type="search"
            class="nx-input search-input"
            [value]="query()"
            (input)="query.set(q.value)"
            placeholder="Tìm kiếm hội thoại..." />
        </div>

        <div class="history-list" role="list">
          @for (item of filtered(); track item.id) {
            <div class="conv-row" [class.active]="item.id === selectedId()" role="listitem">
              <button
                type="button"
                class="conv-pick-btn"
                (click)="selectConversation.emit(item.id); close.emit()">
                <span class="conv-title">{{ item.title }}</span>
                <span class="conv-meta">{{ item.updatedAt | date:'HH:mm · dd/MM' }}</span>
              </button>

              @if (item.id === selectedId()) {
                <button
                  type="button"
                  class="nx-icon-btn conv-delete"
                  (click)="deleteConversation.emit()"
                  [disabled]="managing()"
                  aria-label="Xóa hội thoại này"
                  title="Xóa hội thoại">
                  <jarvis-icon name="trash" [size]="14" />
                </button>
              }
            </div>
          } @empty {
            <p class="history-empty">
              {{ conversations().length ? 'Không tìm thấy hội thoại phù hợp.' : 'Chưa có cuộc hội thoại nào.' }}
            </p>
          }
        </div>

        <footer class="history-foot">
          <button
            type="button"
            class="new-chat-btn"
            (click)="newConversation.emit(); close.emit()"
            [disabled]="managing()">
            <jarvis-icon name="plus" [size]="14" />
            <span>Cuộc trò chuyện mới</span>
          </button>
        </footer>
      </div>
    </nexa-drawer>
  `,
  styles: `
    .history-wrap {
      display: flex;
      flex-direction: column;
      height: 100%;
      min-height: 0;
    }

    .search-box {
      padding: 0.75rem;
    }

    .search-input {
      border-radius: 0.75rem;
      padding: 0.48rem 0.78rem;
      font-size: 0.78rem;
      background: rgba(255, 255, 255, 0.04);
    }

    .history-list {
      flex: 1;
      overflow-y: auto;
      padding: 0 0.55rem 0.75rem;
      display: grid;
      align-content: start;
      gap: 0.25rem;
    }

    .conv-row {
      display: flex;
      align-items: center;
      gap: 0.25rem;
      border-radius: 0.75rem;
      border: 1px solid transparent;
      transition: background 150ms ease, border-color 150ms ease;
    }

    .conv-row:hover {
      background: rgba(255, 255, 255, 0.05);
    }

    .conv-row.active {
      background: rgba(255, 255, 255, 0.06);
      border-color: var(--nx-border-subtle);
    }

    .conv-pick-btn {
      flex: 1;
      min-width: 0;
      padding: 0.65rem 0.75rem;
      border: 0;
      background: transparent;
      text-align: left;
      cursor: pointer;
      display: grid;
      gap: 0.16rem;
    }

    .conv-title {
      font-size: 0.78rem;
      font-weight: 520;
      color: var(--nx-text);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .conv-meta {
      font-size: 0.68rem;
      color: var(--nx-text-muted);
    }

    .conv-delete {
      margin-right: 0.35rem;
      color: var(--nx-text-muted);
    }

    .conv-delete:hover {
      color: #fca5a5;
    }

    .history-empty {
      margin: 2rem 1rem;
      text-align: center;
      font-size: 0.76rem;
      color: var(--nx-text-muted);
    }

    .history-foot {
      padding: 0.75rem;
      border-top: 1px solid var(--nx-border-faint);
    }

    .new-chat-btn {
      width: 100%;
      padding: 0.58rem 0.85rem;
      border-radius: 0.75rem;
      border: 1px solid var(--nx-border);
      background: rgba(255, 255, 255, 0.05);
      color: var(--nx-text);
      font-family: var(--nx-font-sans);
      font-size: 0.78rem;
      font-weight: 520;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 0.45rem;
      cursor: pointer;
      transition: background 150ms ease;
    }

    .new-chat-btn:hover:not(:disabled) {
      background: rgba(255, 255, 255, 0.1);
    }
  `,
})
export class ConversationDrawer {
  readonly open = input(false);
  readonly conversations = input<readonly Conversation[]>([]);
  readonly selectedId = input<string | null>(null);
  readonly managing = input(false);

  readonly close = output<void>();
  readonly selectConversation = output<string>();
  readonly newConversation = output<void>();
  readonly deleteConversation = output<void>();

  readonly query = signal('');

  readonly filtered = computed(() => {
    const q = this.query().trim().toLowerCase();
    const list = this.conversations();
    if (!q) return list;
    return list.filter((item) => item.title.toLowerCase().includes(q));
  });
}
