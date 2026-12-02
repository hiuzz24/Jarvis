import { DatePipe, DOCUMENT } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  HostListener,
  inject,
  OnDestroy,
  OnInit,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { filter, finalize } from 'rxjs';

import {
  buildCommandPaletteItems,
  CommandPaletteItem,
  normalizeSearchText,
} from '../core/navigation/command-palette-model';
import { deriveConnectionStatus } from '../core/navigation/connection-status';
import {
  formatDocumentTitle,
  normalizeSettingsSection,
  SETTINGS_SECTIONS,
  settingsSectionMeta,
} from '../core/navigation/nexa-routes';
import { ChatService, modelDisplayName } from '../core/services/chat-service';
import { DeviceFeed } from '../core/services/device-feed';
import { VoiceSessionService } from '../core/services/voice-session-service';
import { WorkspaceState } from '../core/services/workspace-state';
import { JarvisIcon } from '../shared/icon';
import { NexaSilkEntityComponent } from '../shared/silk-entity';
import { NexaCommandPaletteComponent } from './command-palette';

const STORAGE_SIDEBAR_COLLAPSED = 'nexa.ui.sidebarCollapsed';

function readCollapsed(): boolean {
  try {
    return typeof localStorage !== 'undefined' && localStorage.getItem(STORAGE_SIDEBAR_COLLAPSED) === 'true';
  } catch {
    return false;
  }
}

function writeCollapsed(collapsed: boolean): void {
  try {
    if (typeof localStorage !== 'undefined') {
      localStorage.setItem(STORAGE_SIDEBAR_COLLAPSED, String(collapsed));
    }
  } catch {
    // Ignore storage quota errors.
  }
}

@Component({
  selector: 'jarvis-owner-layout',
  host: { '[attr.data-assistant-phase]': 'state.assistantPhase()' },
  imports: [
    DatePipe,
    JarvisIcon,
    NexaCommandPaletteComponent,
    NexaSilkEntityComponent,
    RouterLink,
    RouterOutlet,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (isAmbientRoute()) {
      <div class="ambient-shell" [class.browser-stage]="!state.isDesktopShell()">
        <router-outlet />
      </div>
    } @else {
      <div
        class="nx-shell"
        [class.sidebar-rail]="isSidebarRailMode()"
        lang="vi">
        @if (overlayDrawerOpen()) {
          <div
            class="sidebar-backdrop"
            (click)="closeDrawer()"
            aria-hidden="true"></div>
        }

        <aside
          class="nx-sidebar"
          [class.is-rail]="isSidebarRailMode()"
          [class.is-overlay]="overlayDrawerOpen()"
          [class.mobile-hidden]="isMobile() && !overlayDrawerOpen()"
          [attr.role]="overlayDrawerOpen() ? 'dialog' : 'complementary'"
          [attr.aria-modal]="overlayDrawerOpen() ? 'true' : null"
          aria-label="Điều hướng và lịch sử hội thoại NEXA">
          @if (isSidebarRailMode() && !overlayDrawerOpen()) {
            <!-- Collapsed Icon Rail (>= 768px) -->
            <div class="rail-inner">
              <div class="rail-top">
                <a routerLink="/" class="rail-brand" aria-label="NEXA" title="Workspace NEXA">
                  <nexa-silk-entity
                    size="xs"
                    [state]="state.aiState()"
                    [reduced]="state.reducedMotion()" />
                </a>

                <button
                  type="button"
                  class="nx-icon-btn"
                  (click)="toggleSidebar()"
                  aria-label="Mở rộng thanh bên"
                  title="Mở rộng thanh bên">
                  <jarvis-icon name="chevron-right" [size]="16" />
                </button>

                <button
                  id="new-chat-btn"
                  type="button"
                  class="nx-icon-btn"
                  (click)="startNewConversation()"
                  aria-label="Cuộc trò chuyện mới"
                  title="Cuộc trò chuyện mới">
                  <jarvis-icon name="plus" [size]="16" />
                </button>

                <button
                  type="button"
                  class="nx-icon-btn"
                  (click)="openPalette()"
                  aria-label="Bảng lệnh nhanh (Ctrl+K)"
                  title="Bảng lệnh (Ctrl+K)">
                  <jarvis-icon name="search" [size]="16" />
                </button>
              </div>

              <div class="rail-foot">
                <button
                  type="button"
                  class="nx-icon-btn"
                  (click)="state.toggleColorMode()"
                  [attr.aria-label]="colorModeButtonLabel()"
                  [title]="colorModeButtonLabel()">
                  <jarvis-icon name="sliders" [size]="15" />
                </button>

                <a
                  id="open-settings-btn"
                  routerLink="/settings/chung"
                  class="nx-icon-btn"
                  [class.active-route]="isSettingsRoute()"
                  aria-label="Cài đặt NEXA"
                  title="Cài đặt">
                  <jarvis-icon name="settings" [size]="16" />
                </a>

                <div
                  class="rail-conn"
                  [title]="connectionStatus().label + ' — ' + connectionStatus().detail"
                  [attr.aria-label]="connectionStatus().label">
                  <span class="status-dot" [attr.data-tone]="connectionStatus().tone"></span>
                  @if (connectionStatus().showRetry) {
                    <button
                      type="button"
                      class="nx-icon-btn retry-icon-btn"
                      (click)="retryFeed()"
                      aria-label="Thử lại ngay"
                      title="Thử lại ngay">
                      <jarvis-icon name="refresh" [size]="14" />
                    </button>
                  }
                </div>
              </div>
            </div>
          } @else {
            <!-- Full Expanded Sidebar / Mobile Drawer -->
            <div class="sidebar-top">
              <a
                routerLink="/"
                class="brand-mark"
                aria-label="NEXA"
                (click)="closeDrawer()">
                <nexa-silk-entity
                  size="xs"
                  [state]="state.aiState()"
                  [reduced]="state.reducedMotion()" />
                <span class="wordmark">NEXA</span>
              </a>

              <button
                type="button"
                class="nx-icon-btn"
                (click)="overlayDrawerOpen() ? closeDrawer() : toggleSidebar()"
                [attr.aria-label]="overlayDrawerOpen() ? 'Đóng thanh bên' : 'Thu gọn thanh bên'"
                [title]="overlayDrawerOpen() ? 'Đóng' : 'Thu gọn thanh bên'">
                <jarvis-icon [name]="overlayDrawerOpen() ? 'x' : 'chevron-left'" [size]="16" />
              </button>
            </div>

            <div class="sidebar-actions">
              <button
                id="new-chat-btn"
                type="button"
                class="new-chat-btn"
                (click)="startNewConversation()">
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
                (input)="searchQuery.set(convSearch.value)"
                placeholder="Tìm cuộc trò chuyện…" />
            </div>

            <div class="conv-section-label">Cuộc trò chuyện</div>
            <div class="conv-list" role="list" aria-label="Danh sách cuộc trò chuyện">
              @for (item of filteredConversations(); track item.id) {
                <div
                  class="conv-row"
                  [class.active]="isWorkspaceRoute() && item.id === state.activeConversationId()"
                  role="listitem">
                  <button
                    type="button"
                    class="conv-pick-btn"
                    (click)="selectConversation(item.id)">
                    <span class="conv-title">{{ item.title || 'Cuộc trò chuyện chưa đặt tên' }}</span>
                    <span class="conv-meta">{{ item.updatedAt | date:'HH:mm · dd/MM' }}</span>
                  </button>

                  <button
                    type="button"
                    class="nx-icon-btn conv-delete"
                    (click)="deleteConversation(item.id)"
                    [disabled]="deletingId() === item.id"
                    aria-label="Xóa hội thoại này"
                    title="Xóa hội thoại">
                    <jarvis-icon name="trash" [size]="14" />
                  </button>
                </div>
              } @empty {
                <p class="conv-empty">
                  {{
                    state.conversations().length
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
                  [class.active-route]="isSettingsRoute()"
                  (click)="closeDrawer()">
                  <jarvis-icon name="settings" [size]="15" />
                  <span>Cài đặt</span>
                </a>

                <button
                  type="button"
                  class="nx-icon-btn mode-toggle-btn"
                  (click)="state.toggleColorMode()"
                  [attr.aria-label]="colorModeButtonLabel()"
                  [title]="colorModeButtonLabel()">
                  <jarvis-icon name="sliders" [size]="15" />
                </button>
              </div>

              <div
                class="conn-indicator"
                [attr.data-tone]="connectionStatus().tone"
                [title]="connectionStatus().detail"
                role="status"
                aria-live="polite">
                <span class="status-dot" [attr.data-tone]="connectionStatus().tone" aria-hidden="true"></span>
                <span class="conn-label">{{ connectionStatus().label }}</span>
                @if (connectionStatus().showRetry) {
                  <button
                    type="button"
                    class="conn-retry-btn"
                    (click)="retryFeed()">
                    Thử lại ngay
                  </button>
                }
              </div>
            </footer>
          }
        </aside>

        <div class="nx-main">
          <!-- Slim Context Header -->
          <header class="sentient-header" aria-label="Tiêu đề ngữ cảnh NEXA">
            <div class="head-left">
              @if (isMobile()) {
                <button
                  id="history-drawer-btn"
                  type="button"
                  class="nx-icon-btn"
                  (click)="toggleMobileDrawer()"
                  [attr.aria-expanded]="overlayDrawerOpen()"
                  aria-label="Mở thanh điều hướng và lịch sử"
                  title="Lịch sử hội thoại">
                  <jarvis-icon name="menu" [size]="17" />
                </button>
              }

              <div class="header-context">
                <span class="header-title">{{ headerContextTitle() }}</span>
                @if (isWorkspaceRoute()) {
                  <a
                    routerLink="/settings/ai"
                    class="model-chip"
                    title="Đổi mô hình AI trong Cài đặt">
                    {{ currentModelLabel() }}
                  </a>
                }
              </div>
            </div>

            <div class="head-right">
              @if (state.pendingApprovalsCount() > 0 && !isWorkspaceRoute()) {
                <a
                  routerLink="/"
                  class="approval-alert"
                  title="Có yêu cầu đang chờ xác nhận">
                  <jarvis-icon name="shield" [size]="14" />
                  <span>Chờ xác nhận ({{ state.pendingApprovalsCount() }})</span>
                </a>
              }

              <button
                type="button"
                class="cmd-trigger-btn"
                (click)="openPalette()"
                aria-label="Mở bảng lệnh nhanh"
                title="Bảng lệnh nhanh (Ctrl+K)">
                <jarvis-icon name="search" [size]="14" />
                <span class="cmd-trigger-text">Tìm nhanh</span>
                <kbd class="cmd-kbd">Ctrl+K</kbd>
              </button>

              <button
                id="switch-ambient-btn"
                type="button"
                class="nx-icon-btn"
                (click)="activateAmbient()"
                aria-label="Chế độ Giọng nói Ambient"
                title="Chế độ Giọng nói (Ambient)">
                <jarvis-icon name="mic" [size]="17" />
              </button>
            </div>
          </header>

          <div class="sentient-stage">
            <router-outlet />
          </div>
        </div>
      </div>

      <nexa-command-palette
        [open]="paletteOpen()"
        [items]="paletteItems()"
        (close)="paletteOpen.set(false)"
        (selectItem)="executePaletteItem($event)" />
    }
  `,
  styles: `
    .ambient-shell {
      width: 100%;
      height: 100dvh;
      overflow: hidden;
      background: transparent;
      display: flex;
      align-items: center;
      justify-content: center;
    }

    .ambient-shell.browser-stage {
      background: var(--nx-bg);
      align-items: flex-end;
      padding-bottom: var(--nx-space-8);
    }

    @media (max-height: 280px) {
      .ambient-shell.browser-stage {
        align-items: center;
        padding-bottom: 0;
      }
    }

    .nx-shell {
      position: relative;
      height: 100dvh;
      min-height: 100dvh;
      width: 100%;
      display: flex;
      background: var(--nx-bg);
      color: var(--nx-text);
      overflow: hidden;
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

    /* Collapsed Rail */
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

    .rail-conn {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--nx-space-1);
      padding-top: var(--nx-space-1);
    }

    .retry-icon-btn {
      width: 28px;
      height: 28px;
      color: var(--nx-danger);
    }

    /* Expanded Sidebar */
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

    /* Sidebar Footer */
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

    .conn-indicator {
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
      padding: 5px var(--nx-space-2);
      border-radius: var(--nx-radius-md);
      background: var(--nx-bg-subtle);
      border: 1px solid var(--nx-border-subtle);
      font-size: var(--nx-text-xs);
      color: var(--nx-text);
      min-width: 0;
    }

    .conn-label {
      flex: 1;
      min-width: 0;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .status-dot {
      width: 8px;
      height: 8px;
      border-radius: 9999px;
      flex-shrink: 0;
      background: var(--nx-muted);
    }

    .status-dot[data-tone='ok'] {
      background: var(--nx-ok);
    }

    .status-dot[data-tone='warn'] {
      background: var(--nx-warn);
    }

    .status-dot[data-tone='danger'] {
      background: var(--nx-danger);
    }

    .conn-retry-btn {
      border: 1px solid var(--nx-border);
      border-radius: var(--nx-radius-sm);
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
      padding: 2px var(--nx-space-2);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-xs);
      font-weight: 600;
      cursor: pointer;
      flex-shrink: 0;
    }

    /* Main Column & Slim Header */
    .nx-main {
      flex: 1;
      min-width: 0;
      min-height: 0;
      display: flex;
      flex-direction: column;
    }

    .sentient-header {
      height: 48px;
      flex-shrink: 0;
      padding: 0 var(--nx-space-4);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--nx-space-3);
      border-bottom: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-raised);
      z-index: 20;
    }

    .head-left,
    .head-right {
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
      min-width: 0;
    }

    .head-left {
      flex: 1;
    }

    .head-right {
      flex-shrink: 0;
    }

    .header-context {
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
      min-width: 0;
    }

    .header-title {
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-md);
      font-weight: 500;
      color: var(--nx-text-strong);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .model-chip {
      display: inline-flex;
      align-items: center;
      padding: 2px var(--nx-space-2);
      border-radius: 9999px;
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-subtle);
      color: var(--nx-muted);
      font-size: var(--nx-text-xs);
      font-weight: 500;
      text-decoration: none;
      white-space: nowrap;
      flex-shrink: 0;
      transition: color var(--nx-dur-2) var(--nx-ease), border-color var(--nx-dur-2) var(--nx-ease);
    }

    .model-chip:hover {
      color: var(--nx-text-strong);
      border-color: var(--nx-border-active);
    }

    .approval-alert {
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-1);
      padding: 4px var(--nx-space-2);
      border-radius: 9999px;
      background: var(--nx-warn-subtle);
      border: 1px solid var(--nx-border);
      color: var(--nx-warn);
      font-size: var(--nx-text-xs);
      font-weight: 600;
      text-decoration: none;
      white-space: nowrap;
    }

    .cmd-trigger-btn {
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-2);
      height: 30px;
      padding: 0 var(--nx-space-2);
      border-radius: var(--nx-radius-md);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-subtle);
      color: var(--nx-muted);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-sm);
      cursor: pointer;
      transition: color var(--nx-dur-2) var(--nx-ease), border-color var(--nx-dur-2) var(--nx-ease);
    }

    .cmd-trigger-btn:hover {
      color: var(--nx-text-strong);
      border-color: var(--nx-border-active);
    }

    .cmd-kbd {
      padding: 1px 5px;
      border-radius: var(--nx-radius-sm);
      background: var(--nx-bg-raised);
      border: 1px solid var(--nx-border-subtle);
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .sentient-stage {
      flex: 1;
      min-width: 0;
      min-height: 0;
      display: flex;
      flex-direction: column;
      overflow: hidden;
    }

    @media (max-width: 767px) {
      .sentient-header {
        padding: 0 var(--nx-space-3);
      }

      .model-chip,
      .cmd-trigger-text,
      .cmd-kbd {
        display: none;
      }
    }

    @media (forced-colors: active) {
      .nx-sidebar,
      .sentient-header,
      .conn-indicator,
      .cmd-trigger-btn,
      .model-chip,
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
export class OwnerLayout implements OnInit, OnDestroy {
  private readonly feed = inject(DeviceFeed);
  private readonly chatApi = inject(ChatService);
  private readonly router = inject(Router);
  private readonly doc = inject(DOCUMENT);
  private readonly destroyRef = inject(DestroyRef);
  readonly voice = inject(VoiceSessionService);
  readonly state = inject(WorkspaceState);

  private readonly navListener = (event: Event) => {
    const detail = (event as CustomEvent<string>).detail;
    if (typeof detail === 'string' && detail.startsWith('/')) {
      void this.router.navigateByUrl(detail);
    }
  };

  readonly url = signal(this.router.url);
  readonly searchQuery = signal('');
  readonly deletingId = signal<string | null>(null);
  readonly paletteOpen = signal(false);
  readonly sidebarCollapsed = signal(readCollapsed());

  readonly isDesktopViewport = signal(
    typeof window !== 'undefined' ? window.innerWidth >= 1024 : true,
  );
  readonly isMobile = signal(
    typeof window !== 'undefined' ? window.innerWidth < 768 : false,
  );

  readonly isSidebarRailMode = computed(() => {
    if (this.isMobile()) return false;
    return this.isDesktopViewport() ? this.sidebarCollapsed() : true;
  });

  readonly overlayDrawerOpen = computed(
    () => !this.isDesktopViewport() && this.state.historyDrawerOpen(),
  );

  readonly filteredConversations = computed(() => {
    const q = normalizeSearchText(this.searchQuery());
    const list = this.state.conversations();
    if (!q) return list;
    return list.filter((item) => normalizeSearchText(item.title).includes(q));
  });

  readonly activeConversationTitle = computed(() => {
    const id = this.state.activeConversationId();
    if (!id) return 'Cuộc trò chuyện mới';
    return (
      this.state.conversations().find((c) => c.id === id)?.title || 'Cuộc trò chuyện hiện tại'
    );
  });

  readonly currentModelLabel = computed(() => modelDisplayName(this.state.selectedModel()));

  readonly connectionStatus = computed(() =>
    deriveConnectionStatus({
      serverConnected: this.feed.connected(),
      showManualRetry: this.feed.showManualRetry(),
      hasPairedDevice: this.state.devices().length > 0,
      agentOnline: this.state.deviceOnline(),
    }),
  );

  readonly colorModeButtonLabel = computed(() =>
    this.state.resolvedColorMode() === 'dark' ? 'Chuyển sang giao diện Sáng' : 'Chuyển sang giao diện Tối',
  );

  readonly paletteItems = computed(() =>
    buildCommandPaletteItems({
      conversations: this.state.conversations(),
      sections: SETTINGS_SECTIONS,
      colorMode: this.state.resolvedColorMode(),
    }),
  );

  readonly headerContextTitle = computed(() => {
    const cleanUrl = this.url().split('?')[0].split('#')[0];
    if (cleanUrl.startsWith('/settings')) {
      const slug = cleanUrl.split('/')[2] ?? 'chung';
      const meta = settingsSectionMeta(normalizeSettingsSection(slug));
      return `Cài đặt · ${meta.label}`;
    }
    return this.activeConversationTitle();
  });

  constructor() {
    this.router.events
      .pipe(
        filter((e): e is NavigationEnd => e instanceof NavigationEnd),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((e) => {
        this.url.set(e.urlAfterRedirects);
        this.state.historyDrawerOpen.set(false);
      });

    // Clear canvas background cleanly ONLY on frameless native Desktop Ambient window
    effect(() => {
      if (this.doc?.documentElement) {
        const useTransparent = this.isAmbientRoute() && this.state.isDesktopShell();
        this.doc.documentElement.dataset['surface'] = useTransparent ? 'ambient' : 'workspace';
      }
    });

    // Update browser document title when approvals wait for owner
    effect(() => {
      if (this.doc) {
        this.doc.title = formatDocumentTitle(this.state.pendingApprovalsCount());
      }
    });

    if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
      const desktopMql = window.matchMedia('(min-width: 1024px)');
      const tabletUpMql = window.matchMedia('(min-width: 768px)');
      const syncViewport = () => {
        const desktop = desktopMql.matches;
        const mobile = !tabletUpMql.matches;
        this.isDesktopViewport.set(desktop);
        this.isMobile.set(mobile);
        if (desktop && this.state.historyDrawerOpen()) {
          this.state.historyDrawerOpen.set(false);
        }
      };
      syncViewport();
      desktopMql.addEventListener('change', syncViewport);
      tabletUpMql.addEventListener('change', syncViewport);
      this.destroyRef.onDestroy(() => {
        desktopMql.removeEventListener('change', syncViewport);
        tabletUpMql.removeEventListener('change', syncViewport);
      });
    }
  }

  isAmbientRoute(): boolean {
    return this.url().startsWith('/ambient');
  }

  isWorkspaceRoute(): boolean {
    const u = this.url().split('?')[0];
    return u === '/' || u === '/chat';
  }

  isSettingsRoute(): boolean {
    return this.url().startsWith('/settings') || this.url().startsWith('/devices');
  }

  ngOnInit(): void {
    this.state.initSession(this.destroyRef);
    this.feed.connect();
    if (typeof window !== 'undefined') {
      window.addEventListener('nexa-navigate', this.navListener);
    }
  }

  ngOnDestroy(): void {
    if (typeof window !== 'undefined') {
      window.removeEventListener('nexa-navigate', this.navListener);
    }
    if (this.doc) {
      this.doc.title = 'NEXA';
    }
    this.feed.disconnect();
  }

  @HostListener('document:keydown', ['$event'])
  onGlobalKeyDown(event: KeyboardEvent): void {
    if (this.isAmbientRoute()) return;

    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      this.paletteOpen.update((v) => !v);
      return;
    }

    if (event.key === 'Escape') {
      if (this.paletteOpen()) {
        event.preventDefault();
        this.paletteOpen.set(false);
      } else if (this.overlayDrawerOpen()) {
        event.preventDefault();
        this.closeDrawer();
      }
    }
  }

  toggleSidebar(): void {
    if (!this.isDesktopViewport()) {
      this.state.toggleHistoryDrawer();
      return;
    }
    const next = !this.sidebarCollapsed();
    this.sidebarCollapsed.set(next);
    writeCollapsed(next);
  }

  toggleMobileDrawer(): void {
    this.state.toggleHistoryDrawer();
  }

  closeDrawer(): void {
    this.state.toggleHistoryDrawer(false);
  }

  openPalette(): void {
    this.paletteOpen.set(true);
  }

  retryFeed(): void {
    this.feed.retryConnection();
  }

  selectConversation(id: string): void {
    if (!id) return;
    this.state.setActiveConversation(id);
    this.closeDrawer();
    if (!this.isWorkspaceRoute()) {
      void this.router.navigate(['/']);
    }
  }

  startNewConversation(): void {
    this.state.setActiveConversation(null);
    this.state.dismissAmbientOutcome(null);
    this.closeDrawer();
    if (!this.isWorkspaceRoute()) {
      void this.router.navigate(['/']);
    }
  }

  deleteConversation(id: string): void {
    if (
      !id ||
      this.deletingId() ||
      !window.confirm('Xóa cuộc trò chuyện này và toàn bộ lịch sử?')
    ) {
      return;
    }
    this.deletingId.set(id);
    this.chatApi
      .delete(id)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.deletingId.set(null)),
      )
      .subscribe({
        next: () => {
          this.state.conversations.update((prev) => prev.filter((c) => c.id !== id));
          if (this.state.activeConversationId() === id) {
            this.state.setActiveConversation(this.state.conversations()[0]?.id ?? null);
          }
        },
        error: () => {},
      });
  }

  activateAmbient(): void {
    this.voice.start();
  }

  executePaletteItem(item: CommandPaletteItem): void {
    switch (item.kind) {
      case 'new-chat':
        this.startNewConversation();
        break;
      case 'start-voice':
        this.activateAmbient();
        break;
      case 'open-ambient':
        this.state.switchMode('ambient');
        break;
      case 'toggle-color-mode':
        this.state.toggleColorMode();
        break;
      case 'select-conversation':
        if (item.conversationId) {
          this.selectConversation(item.conversationId);
        }
        break;
      case 'navigate':
        if (item.route) {
          this.closeDrawer();
          void this.router.navigateByUrl(item.route);
        }
        break;
    }
  }
}
