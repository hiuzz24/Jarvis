import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';

import type { ConnectionStatusView } from '../core/navigation/connection-status';
import type { Conversation } from '../core/services/chat-service';
import { JarvisIcon } from '../shared/icon';
import { NexaSilkEntityComponent, SilkEntityState } from '../shared/silk-entity';
import { NexaConnectionIndicatorComponent } from './connection-indicator';

@Component({
  selector: 'nexa-owner-sidebar',
  imports: [
    DatePipe,
    JarvisIcon,
    NexaConnectionIndicatorComponent,
    NexaSilkEntityComponent,
    RouterLink,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (overlayOpen()) {
      <div
        class="sidebar-backdrop"
        (click)="closeDrawer.emit()"
        aria-hidden="true"></div>
    }

    <aside
      class="nx-sidebar"
      [class.is-rail]="railMode()"
      [class.is-overlay]="overlayOpen()"
      [class.mobile-hidden]="mobile() && !overlayOpen()"
      [attr.role]="overlayOpen() ? 'dialog' : 'complementary'"
      [attr.aria-modal]="overlayOpen() ? 'true' : null"
      aria-label="Điều hướng và lịch sử hội thoại NEXA">
      @if (railMode() && !overlayOpen()) {
        <div class="rail-inner">
          <div class="rail-top">
            <a routerLink="/" class="rail-brand" aria-label="NEXA" title="Workspace NEXA">
              <nexa-silk-entity
                size="xs"
                [state]="aiState()"
                [reduced]="reducedMotion()" />
            </a>

            <button
              type="button"
              class="nx-icon-btn"
              (click)="toggleSidebar.emit()"
              aria-label="Mở rộng thanh bên"
              title="Mở rộng thanh bên">
              <jarvis-icon name="chevron-right" [size]="16" />
            </button>

            <button
              id="new-chat-btn"
              type="button"
              class="nx-icon-btn"
              (click)="newConversation.emit()"
              aria-label="Cuộc trò chuyện mới"
              title="Cuộc trò chuyện mới">
              <jarvis-icon name="plus" [size]="16" />
            </button>

            <button
              type="button"
              class="nx-icon-btn"
              (click)="openPalette.emit()"
              aria-label="Bảng lệnh nhanh (Ctrl+K)"
              title="Bảng lệnh (Ctrl+K)">
              <jarvis-icon name="search" [size]="16" />
            </button>
          </div>

          <div class="rail-foot">
            <button
              type="button"
              class="nx-icon-btn"
              (click)="toggleColorMode.emit()"
              [attr.aria-label]="colorModeLabel()"
              [title]="colorModeLabel()">
              <jarvis-icon name="sliders" [size]="15" />
            </button>

            <a
              id="open-settings-btn"
              routerLink="/settings/chung"
              class="nx-icon-btn"
              [class.active-route]="settingsRoute()"
              aria-label="Cài đặt NEXA"
              title="Cài đặt">
              <jarvis-icon name="settings" [size]="16" />
            </a>

            <nexa-connection-indicator
              [compact]="true"
              [status]="connectionStatus()"
              (retry)="retryFeed.emit()" />
          </div>
        </div>
      } @else {
        <div class="sidebar-top">
          <a
            routerLink="/"
            class="brand-mark"
            aria-label="NEXA"
            (click)="closeDrawer.emit()">
            <nexa-silk-entity
              size="xs"
              [state]="aiState()"
              [reduced]="reducedMotion()" />
            <span class="wordmark">NEXA</span>
          </a>

          <button
            type="button"
            class="nx-icon-btn"
            (click)="overlayOpen() ? closeDrawer.emit() : toggleSidebar.emit()"
            [attr.aria-label]="overlayOpen() ? 'Đóng thanh bên' : 'Thu gọn thanh bên'"
            [title]="overlayOpen() ? 'Đóng' : 'Thu gọn thanh bên'">
            <jarvis-icon [name]="overlayOpen() ? 'x' : 'chevron-left'" [size]="16" />
          </button>
        </div>

        <div class="sidebar-actions">
          <button
            id="new-chat-btn"
            type="button"
            class="new-chat-btn"
            (click)="newConversation.emit()">
            <jarvis-icon name="plus" [size]="15" />
            <span>Cuộc trò chuyện mới</span>
          </button>
        </div>

        <div class="sidebar-search">
          <label class="sr-only" for="sidebar-conv-search">Tìm cuộc trò chuyện</label>
          <input
            #convSearch
            id="sidebar-conv-search"
            type="search"
            class="nx-input conv-search-input"
            [value]="searchQuery()"
            (input)="searchChange.emit(convSearch.value)"
            placeholder="Tìm cuộc trò chuyện…" />
        </div>

        <div class="conv-section-label">Cuộc trò chuyện</div>
        <div class="conv-list" role="list" aria-label="Danh sách cuộc trò chuyện">
          @for (item of conversations(); track item.id) {
            <div
              class="conv-row"
              [class.active]="workspaceRoute() && item.id === activeConversationId()"
              role="listitem">
              <button
                type="button"
                class="conv-pick-btn"
                (click)="selectConversation.emit(item.id)">
                <span class="conv-title">{{ item.title || 'Cuộc trò chuyện chưa đặt tên' }}</span>
                <span class="conv-meta">{{ item.updatedAt | date:'HH:mm · dd/MM' }}</span>
              </button>

              <button
                type="button"
                class="nx-icon-btn conv-delete"
                (click)="deleteConversation.emit(item.id)"
                [disabled]="deletingId() === item.id"
                aria-label="Xóa hội thoại này"
                title="Xóa hội thoại">
                <jarvis-icon name="trash" [size]="14" />
              </button>
            </div>
          } @empty {
            <p class="conv-empty">
              {{
                hasAnyConversations()
                  ? 'Không tìm thấy hội thoại phù hợp.'
                  : 'Chưa có cuộc hội thoại nào.'
              }}
            </p>
          }
        </div>

        <footer class="sidebar-foot">
          <div class="foot-links">
            <a
              id="open-settings-btn"
              routerLink="/settings/chung"
              class="foot-link"
              [class.active-route]="settingsRoute()"
              (click)="closeDrawer.emit()">
              <jarvis-icon name="settings" [size]="15" />
              <span>Cài đặt</span>
            </a>

            <button
              type="button"
              class="nx-icon-btn mode-toggle-btn"
              (click)="toggleColorMode.emit()"
              [attr.aria-label]="colorModeLabel()"
              [title]="colorModeLabel()">
              <jarvis-icon name="sliders" [size]="15" />
            </button>
          </div>

          <nexa-connection-indicator
            [compact]="false"
            [status]="connectionStatus()"
            (retry)="retryFeed.emit()" />
        </footer>
      }
    </aside>
  `,
  styles: `
    :host {
      display: contents;
    }

    .sr-only {
      position: absolute;
      width: 1px;
      height: 1px;
      padding: 0;
      margin: -1px;
      overflow: hidden;
      clip: rect(0, 0, 0, 0);
      white-space: nowrap;
      border: 0;
    }

    .sidebar-backdrop {
      position: fixed;
      inset: 0;
      z-index: 44;
      background: var(--nx-scrim);
    }

    .nx-sidebar {
      width: 264px;
      flex-shrink: 0;
      height: 100%;
      display: flex;
      flex-direction: column;
      background: var(--nx-bg-raised);
      border-right: 1px solid var(--nx-border-subtle);
      z-index: 45;
      transition: width var(--nx-dur-3) var(--nx-ease);
    }

    .nx-sidebar.is-rail {
      width: 56px;
    }

    .nx-sidebar.is-overlay {
      position: fixed;
      left: 0;
      top: 0;
      bottom: 0;
      width: min(280px, 86vw);
      box-shadow: var(--nx-shadow-window);
    }

    .nx-sidebar.mobile-hidden {
      display: none;
    }

    .rail-inner {
      height: 100%;
      padding: var(--nx-space-3) 0;
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: space-between;
    }

    .rail-top,
    .rail-foot {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--nx-space-2);
    }

    .rail-brand {
      width: 34px;
      height: 34px;
      display: inline-grid;
      place-items: center;
      border-radius: var(--nx-radius-md);
      text-decoration: none;
    }

    .sidebar-top {
      height: 48px;
      padding: 0 var(--nx-space-3);
      display: flex;
      align-items: center;
      justify-content: space-between;
      border-bottom: 1px solid var(--nx-border-subtle);
      flex-shrink: 0;
    }

    .brand-mark {
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-2);
      text-decoration: none;
      color: var(--nx-text-strong);
      padding: var(--nx-space-1) var(--nx-space-2);
      border-radius: var(--nx-radius-sm);
    }

    .wordmark {
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-sm);
      font-weight: 600;
      letter-spacing: 0.14em;
      text-transform: uppercase;
    }

    .sidebar-actions {
      padding: var(--nx-space-3) var(--nx-space-3) var(--nx-space-2);
      flex-shrink: 0;
    }

    .new-chat-btn {
      width: 100%;
      padding: var(--nx-space-2) var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      border: 1px solid var(--nx-border);
      background: var(--nx-control-bg);
      color: var(--nx-text-strong);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-sm);
      font-weight: 500;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: var(--nx-space-2);
      cursor: pointer;
      transition: background var(--nx-dur-2) var(--nx-ease), border-color var(--nx-dur-2) var(--nx-ease);
    }

    .new-chat-btn:hover {
      background: var(--nx-control-hover);
      border-color: var(--nx-border-active);
    }

    .new-chat-btn:focus-visible,
    .conv-pick-btn:focus-visible,
    .foot-link:focus-visible,
    .brand-mark:focus-visible,
    .rail-brand:focus-visible {
      outline: var(--nx-focus);
      outline-offset: 2px;
    }

    .sidebar-search {
      padding: 0 var(--nx-space-3) var(--nx-space-2);
      flex-shrink: 0;
    }

    .conv-search-input {
      padding: 6px var(--nx-space-3);
      font-size: var(--nx-text-sm);
      border-radius: var(--nx-radius-md);
    }

    .conv-section-label {
      padding: var(--nx-space-1) var(--nx-space-4);
      font-size: var(--nx-text-xs);
      font-weight: 600;
      color: var(--nx-muted);
      flex-shrink: 0;
    }

    .conv-list {
      flex: 1;
      min-height: 0;
      overflow-y: auto;
      padding: 0 var(--nx-space-2) var(--nx-space-3);
      display: grid;
      align-content: start;
      gap: 2px;
    }

    .conv-row {
      display: flex;
      align-items: center;
      gap: var(--nx-space-1);
      border-radius: var(--nx-radius-md);
      border: 1px solid transparent;
      transition: background var(--nx-dur-2) var(--nx-ease), border-color var(--nx-dur-2) var(--nx-ease);
    }

    .conv-row:hover {
      background: var(--nx-bg-subtle);
    }

    .conv-row.active {
      background: var(--nx-accent-subtle);
      border-color: var(--nx-border-focus);
    }

    .conv-pick-btn {
      flex: 1;
      min-width: 0;
      padding: var(--nx-space-2) var(--nx-space-3);
      border: 0;
      border-radius: var(--nx-radius-md);
      background: transparent;
      text-align: left;
      cursor: pointer;
      display: grid;
      gap: 2px;
    }

    .conv-title {
      font-size: var(--nx-text-sm);
      font-weight: 500;
      color: var(--nx-text-strong);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .conv-meta {
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .conv-delete {
      margin-right: var(--nx-space-1);
      width: 28px;
      height: 28px;
      opacity: 0;
      color: var(--nx-muted);
      flex-shrink: 0;
    }

    .conv-row:hover .conv-delete,
    .conv-row:focus-within .conv-delete,
    .conv-row.active .conv-delete {
      opacity: 1;
    }

    .conv-delete:hover,
    .conv-delete:focus-visible {
      color: var(--nx-danger);
    }

    .conv-empty {
      margin: var(--nx-space-6) var(--nx-space-3);
      text-align: center;
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }

    .sidebar-foot {
      padding: var(--nx-space-2) var(--nx-space-3) var(--nx-space-3);
      border-top: 1px solid var(--nx-border-subtle);
      display: grid;
      gap: var(--nx-space-2);
      flex-shrink: 0;
    }

    .foot-links {
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
    }

    .foot-link {
      flex: 1;
      min-width: 0;
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-2);
      padding: 6px var(--nx-space-2);
      border-radius: var(--nx-radius-md);
      color: var(--nx-text);
      font-size: var(--nx-text-sm);
      font-weight: 500;
      text-decoration: none;
      transition: background var(--nx-dur-2) var(--nx-ease), color var(--nx-dur-2) var(--nx-ease);
    }

    .foot-link:hover {
      background: var(--nx-bg-subtle);
      color: var(--nx-text-strong);
    }

    .foot-link.active-route,
    .active-route {
      background: var(--nx-accent-subtle);
      color: var(--nx-accent);
    }

    @media (forced-colors: active) {
      .nx-sidebar,
      .new-chat-btn {
        border-color: CanvasText;
      }

      .conv-row.active,
      .foot-link.active-route {
        background: Highlight;
        color: HighlightText;
        border-color: Highlight;
      }
    }
  `,
})
export class NexaOwnerSidebarComponent {
  readonly railMode = input<boolean>(false);
  readonly overlayOpen = input<boolean>(false);
  readonly mobile = input<boolean>(false);
  readonly settingsRoute = input<boolean>(false);
  readonly workspaceRoute = input<boolean>(true);
  readonly aiState = input.required<SilkEntityState>();
  readonly reducedMotion = input<boolean>(false);
  readonly conversations = input.required<readonly Conversation[]>();
  readonly hasAnyConversations = input<boolean>(false);
  readonly activeConversationId = input<string | null>(null);
  readonly deletingId = input<string | null>(null);
  readonly searchQuery = input<string>('');
  readonly colorModeLabel = input.required<string>();
  readonly connectionStatus = input.required<ConnectionStatusView>();

  readonly toggleSidebar = output<void>();
  readonly closeDrawer = output<void>();
  readonly newConversation = output<void>();
  readonly openPalette = output<void>();
  readonly searchChange = output<string>();
  readonly selectConversation = output<string>();
  readonly deleteConversation = output<string>();
  readonly toggleColorMode = output<void>();
  readonly retryFeed = output<void>();
}
