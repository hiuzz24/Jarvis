import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';

import { JarvisIcon } from '../shared/icon';

@Component({
  selector: 'nexa-owner-header',
  imports: [JarvisIcon, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="sentient-header" aria-label="Tiêu đề ngữ cảnh NEXA">
      <div class="head-left">
        @if (mobile()) {
          <button
            id="history-drawer-btn"
            type="button"
            class="nx-icon-btn"
            (click)="toggleMobileDrawer.emit()"
            [attr.aria-expanded]="overlayOpen()"
            aria-label="Mở thanh điều hướng và lịch sử"
            title="Lịch sử hội thoại">
            <jarvis-icon name="menu" [size]="17" />
          </button>
        }

        <div class="header-context">
          <span class="header-title">{{ title() }}</span>
          @if (workspaceRoute()) {
            <a
              routerLink="/settings/ai"
              class="model-chip"
              title="Đổi mô hình AI trong Cài đặt">
              {{ modelLabel() }}
            </a>
          }
        </div>
      </div>

      <div class="head-right">
        @if (pendingApprovalsCount() > 0 && !workspaceRoute()) {
          <a
            routerLink="/"
            class="approval-alert"
            title="Có yêu cầu đang chờ xác nhận">
            <jarvis-icon name="shield" [size]="14" />
            <span>Chờ xác nhận ({{ pendingApprovalsCount() }})</span>
          </a>
        }

        <button
          type="button"
          class="cmd-trigger-btn"
          (click)="openPalette.emit()"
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
          (click)="activateAmbient.emit()"
          aria-label="Chế độ Giọng nói Ambient"
          title="Chế độ Giọng nói (Ambient)">
          <jarvis-icon name="mic" [size]="17" />
        </button>
      </div>
    </header>
  `,
  styles: `
    :host {
      display: block;
      flex-shrink: 0;
    }

    .sentient-header {
      height: 48px;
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

    .model-chip:focus-visible,
    .approval-alert:focus-visible,
    .cmd-trigger-btn:focus-visible {
      outline: var(--nx-focus);
      outline-offset: 2px;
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
      .sentient-header,
      .cmd-trigger-btn,
      .model-chip {
        border-color: CanvasText;
      }
    }
  `,
})
export class NexaOwnerHeaderComponent {
  readonly mobile = input<boolean>(false);
  readonly overlayOpen = input<boolean>(false);
  readonly workspaceRoute = input<boolean>(true);
  readonly title = input.required<string>();
  readonly modelLabel = input<string>('');
  readonly pendingApprovalsCount = input<number>(0);

  readonly toggleMobileDrawer = output<void>();
  readonly openPalette = output<void>();
  readonly activateAmbient = output<void>();
}
