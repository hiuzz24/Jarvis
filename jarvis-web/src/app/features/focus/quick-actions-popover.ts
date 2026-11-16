import { ChangeDetectionStrategy, Component, HostListener, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';

import { JarvisIcon } from '../../shared/icon';

@Component({
  selector: 'jarvis-quick-actions-popover',
  imports: [RouterLink, JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (open()) {
      <div class="qa-backdrop" (click)="close.emit()" aria-hidden="true"></div>
      <div class="qa-menu" role="menu" aria-label="Tác vụ nhanh">
        <a routerLink="/tools" [queryParams]="{ tab: 'apps' }" class="qa-item" role="menuitem" (click)="close.emit()">
          <jarvis-icon name="app" [size]="16" />
          <div>
            <strong>Mở ứng dụng</strong>
            <span>Chọn phần mềm đã cài đặt trên Windows</span>
          </div>
        </a>

        <button type="button" class="qa-item" role="menuitem" (click)="pickPrompt.emit('Mở YouTube cho tôi.'); close.emit()">
          <jarvis-icon name="globe" [size]="16" />
          <div>
            <strong>Mở website</strong>
            <span>Mở nhanh trang web qua trình duyệt Agent</span>
          </div>
        </button>

        <button
          type="button"
          class="qa-item"
          role="menuitem"
          [disabled]="!deviceOnline() || busy()"
          (click)="checkSystem.emit(); close.emit()">
          <jarvis-icon name="cpu" [size]="16" />
          <div>
            <strong>Kiểm tra máy tính</strong>
            <span>Đo CPU, RAM thực tế qua Windows Agent</span>
          </div>
        </button>

        <a routerLink="/tools" class="qa-item" role="menuitem" (click)="close.emit()">
          <jarvis-icon name="tools" [size]="16" />
          <div>
            <strong>Xem công cụ</strong>
            <span>Quản lý quyền và điều phối thiết bị</span>
          </div>
        </a>
      </div>
    }
  `,
  styles: `
    .qa-backdrop {
      position: fixed;
      inset: 0;
      z-index: 32;
    }

    .qa-menu {
      position: absolute;
      bottom: calc(100% + 10px);
      left: 0;
      width: min(310px, calc(100vw - 2rem));
      z-index: 36;
      display: grid;
      gap: 0.25rem;
      padding: 0.45rem;
      border-radius: var(--radius-lg);
      border: 1px solid rgba(148, 163, 184, 0.16);
      background: rgba(12, 18, 32, 0.98);
      box-shadow: 0 18px 46px rgba(2, 6, 16, 0.65);
    }

    .qa-item {
      display: flex;
      align-items: flex-start;
      gap: 0.7rem;
      width: 100%;
      padding: 0.58rem 0.68rem;
      border-radius: var(--radius-md);
      border: none;
      background: transparent;
      color: var(--text-primary);
      text-decoration: none;
      font: inherit;
      text-align: left;
      cursor: pointer;
      transition: background var(--transition-fast);
    }

    .qa-item:hover:not(:disabled) {
      background: rgba(56, 189, 248, 0.1);
    }

    .qa-item:disabled {
      opacity: 0.45;
      cursor: not-allowed;
    }

    .qa-item jarvis-icon {
      color: var(--accent-primary);
      margin-top: 2px;
    }

    .qa-item div {
      display: grid;
      gap: 0.1rem;
    }

    .qa-item strong {
      font-size: var(--text-xs);
      font-weight: 600;
    }

    .qa-item span {
      font-size: 0.72rem;
      color: var(--text-muted);
    }
  `,
})
export class QuickActionsPopover {
  readonly open = input(false);
  readonly deviceOnline = input(false);
  readonly busy = input(false);

  readonly close = output<void>();
  readonly pickPrompt = output<string>();
  readonly checkSystem = output<void>();

  @HostListener('document:keydown.escape')
  onEscape(): void {
    if (this.open()) this.close.emit();
  }
}

