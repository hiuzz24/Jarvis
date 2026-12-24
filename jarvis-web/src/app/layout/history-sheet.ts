import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import type { ConnectionStatusView } from '../core/navigation/connection-status';
import type { Conversation } from '../core/services/chat-service';
import { JarvisIcon } from '../shared/icon';
import { NexaConnectionIndicatorComponent } from './connection-indicator';

@Component({
  selector: 'nexa-history-sheet',
  imports: [DatePipe, JarvisIcon, NexaConnectionIndicatorComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section aria-labelledby="history-title">
      <header>
        <h2 id="history-title">Các phiên của bạn</h2>
        <button type="button" class="nx-icon-btn" id="new-chat-btn" title="Phiên mới"
          aria-label="Phiên mới" (click)="newConversation.emit()">
          <jarvis-icon name="plus" [size]="18" />
        </button>
        <button type="button" class="nx-icon-btn" aria-label="Đóng lịch sử" (click)="closeDrawer.emit()">
          <jarvis-icon name="x" [size]="18" />
        </button>
      </header>
      <input #search type="search" class="nx-input" autofocus aria-label="Tìm hội thoại"
        placeholder="Tìm phiên…" [value]="searchQuery()" (input)="searchChange.emit(search.value)" />
      @if (pendingApprovalsCount()) {
        <button type="button" class="nx-btn secondary sm" (click)="closeDrawer.emit()">
          Xem {{ pendingApprovalsCount() }} yêu cầu chờ duyệt
        </button>
      }
      <ul aria-label="Danh sách hội thoại">
        @for (item of conversations(); track item.id) {
          <li class="conv-row" [class.active]="item.id === activeConversationId()">
            <button type="button" class="choose" [attr.aria-current]="item.id === activeConversationId() ? 'true' : null"
              (click)="selectConversation.emit(item.id)">
              <span>{{ item.title || 'Phiên chưa đặt tên' }}</span>
              <small>{{ item.updatedAt | date:'HH:mm · dd/MM' }}</small>
            </button>
            <button type="button" class="nx-icon-btn conv-delete"
              [attr.aria-label]="'Xóa hội thoại ' + item.title" title="Xóa hội thoại"
              (click)="deleteConversation.emit(item.id)" [disabled]="deletingId() !== null">
              <jarvis-icon name="trash" [size]="15" />
            </button>
          </li>
        } @empty {
          <li class="empty">{{ hasAnyConversations() ? 'Không tìm thấy hội thoại phù hợp.' : 'Chưa có hội thoại nào.' }}</li>
        }
      </ul>
      <footer>
        <nexa-connection-indicator [status]="connectionStatus()" (retry)="retryFeed.emit()" />
        <button type="button" class="nx-icon-btn" [attr.aria-label]="colorModeLabel()"
          [title]="colorModeLabel()" (click)="toggleColorMode.emit()">
          <jarvis-icon name="sliders" [size]="16" />
        </button>
      </footer>
    </section>
  `,
  styles: `
    :host { display:flex; flex:1; min-height:0; color:var(--nx-text); }
    section { display:flex; flex-direction:column; min-height:0; width:100%; padding:8px 18px 14px; gap:10px; }
    header,footer,.conv-row { display:flex; align-items:center; gap:6px; }h2 { flex:1; font:500 14px/1.5 var(--nx-font-sans); margin:0; letter-spacing:-.01em; }
    input { min-width:0; width:100%; height:34px; box-sizing:border-box; padding:0 10px; border:0; border-radius:9px; background:var(--nx-float-subtle); color:var(--nx-text); box-shadow:none; font:400 12px/1.5 var(--nx-font-sans); }
    ul { min-height:0; overflow:auto; flex:1; list-style:none; margin:0; padding:0; }.conv-row { border-radius:9px; padding:1px 7px; }.conv-row:hover,.conv-row:focus-within,.conv-row.active { background:var(--nx-float-subtle); }
    .choose { flex:1; min-width:0; border:0; background:transparent; color:inherit; padding:10px 0; text-align:left; cursor:pointer; font:400 13px/1.5 var(--nx-font-sans); }.choose span { display:block; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }small,.empty { color:var(--nx-muted); font:400 11px/1.5 var(--nx-font-sans); }.empty { padding:20px 0; }
    .conv-delete { color:var(--nx-danger); }footer { justify-content:space-between; border-top:1px solid var(--nx-float-border); padding-top:8px; }
    button:focus-visible,input:focus-visible { outline:2px solid currentColor; outline-offset:2px; }
    @media(hover:hover) { .conv-delete { opacity:0; }.conv-row:hover .conv-delete,.conv-row:focus-within .conv-delete { opacity:1; } }
    @media(forced-colors:active) { input,.conv-row.active { background:Canvas; color:CanvasText; border:1px solid CanvasText; } }
  `,
})
export class NexaHistorySheetComponent {
  readonly conversations = input.required<readonly Conversation[]>();
  readonly hasAnyConversations = input(false);
  readonly activeConversationId = input<string | null>(null);
  readonly deletingId = input<string | null>(null);
  readonly searchQuery = input('');
  readonly colorModeLabel = input.required<string>();
  readonly connectionStatus = input.required<ConnectionStatusView>();
  readonly pendingApprovalsCount = input(0);

  readonly closeDrawer = output<void>();
  readonly newConversation = output<void>();
  readonly searchChange = output<string>();
  readonly selectConversation = output<string>();
  readonly deleteConversation = output<string>();
  readonly toggleColorMode = output<void>();
  readonly retryFeed = output<void>();
}
