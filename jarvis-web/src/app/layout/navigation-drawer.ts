import { ChangeDetectionStrategy, Component, effect, ElementRef, HostListener, input, output, viewChild } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';

import { JarvisIcon, JarvisIconName } from '../shared/icon';

export interface FocusNavItem {
  readonly path: string;
  readonly label: string;
  readonly icon: JarvisIconName;
  readonly exact?: boolean;
  readonly queryParams?: Record<string, string>;
}

export const FOCUS_NAV_ITEMS: readonly FocusNavItem[] = [
  { path: '/', label: 'Trợ lý AI', icon: 'sparkles', exact: true },
  { path: '/chat', label: 'Trò chuyện', icon: 'chat' },
  { path: '/tools', label: 'Công cụ', icon: 'tools', exact: true },
  { path: '/tools', label: 'Ứng dụng', icon: 'app', exact: true, queryParams: { tab: 'apps' } },
  { path: '/history', label: 'Lịch sử', icon: 'history' },
  { path: '/settings', label: 'Cài đặt', icon: 'settings' },
];

@Component({
  selector: 'jarvis-navigation-drawer',
  imports: [RouterLink, RouterLinkActive, JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (open()) {
      <div class="drawer-backdrop" (click)="close.emit()" aria-hidden="true"></div>
      <aside
        #drawerEl
        id="jarvis-nav-drawer"
        class="nav-drawer"
        role="dialog"
        aria-modal="true"
        aria-label="Điều hướng NEXA">
        <div class="drawer-head">
          <div class="drawer-brand">
            <span class="drawer-dot" aria-hidden="true"></span>
            <strong>NEXA</strong>
          </div>
          <button
            #closeBtn
            type="button"
            class="icon-close-btn"
            (click)="close.emit()"
            aria-label="Đóng menu điều hướng">
            <jarvis-icon name="x" [size]="18" />
          </button>
        </div>

        <nav class="drawer-nav" aria-label="Main navigation">
          @for (item of items; track item.label) {
            <a
              [routerLink]="item.path"
              [queryParams]="item.queryParams ?? null"
              routerLinkActive="active"
              [routerLinkActiveOptions]="{
                paths: item.exact ? 'exact' : 'subset',
                queryParams: 'exact',
                matrixParams: 'ignored',
                fragment: 'ignored'
              }"
              ariaCurrentWhenActive="page"
              (click)="close.emit()">
              <jarvis-icon [name]="item.icon" [size]="18" />
              <span class="nav-label">{{ item.label }}</span>
              @if (item.path === '/history' && pendingApprovals() > 0) {
                <span class="nav-badge">{{ pendingApprovals() }}</span>
              }
            </a>
          }
        </nav>

        <div class="drawer-footer">
          <a
            routerLink="/devices"
            routerLinkActive="active"
            ariaCurrentWhenActive="page"
            class="footer-link"
            (click)="close.emit()">
            <jarvis-icon name="devices" [size]="18" />
            <span>Thiết bị Agent</span>
          </a>
          <button
            type="button"
            class="footer-btn"
            (click)="logout.emit()"
            [disabled]="logoutBusy()">
            <jarvis-icon name="logout" [size]="18" />
            <span>{{ logoutBusy() ? 'Đang thoát…' : 'Đăng xuất' }}</span>
          </button>
        </div>
      </aside>
    }
  `,
  styles: `
    .drawer-backdrop {
      position: fixed;
      inset: 0;
      z-index: 40;
      background: rgba(3, 6, 13, 0.58);
      backdrop-filter: blur(4px);
    }

    .nav-drawer {
      position: fixed;
      top: 0;
      left: 0;
      bottom: 0;
      width: 264px;
      z-index: 45;
      display: flex;
      flex-direction: column;
      padding: 1rem 0.85rem;
      background: rgba(11, 17, 29, 0.98);
      border-right: 1px solid var(--border-subtle);
      box-shadow: 18px 0 48px rgba(0, 0, 0, 0.48);
    }

    .drawer-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 0.15rem 0.3rem 0.95rem;
      border-bottom: 1px solid var(--border-subtle);
      margin-bottom: 0.75rem;
    }

    .drawer-brand {
      display: flex;
      align-items: center;
      gap: 0.6rem;
      color: var(--text-primary);
      letter-spacing: 0.1em;
      font-size: 0.96rem;
    }

    .drawer-dot {
      width: 10px;
      height: 10px;
      border-radius: 50%;
      background: var(--accent-primary);
      box-shadow: 0 0 10px rgba(56, 189, 248, 0.55);
    }

    .icon-close-btn {
      width: 32px;
      height: 32px;
      display: grid;
      place-items: center;
      border-radius: var(--radius-sm);
      border: 1px solid transparent;
      background: transparent;
      color: var(--text-secondary);
      cursor: pointer;
    }

    .icon-close-btn:hover {
      background: var(--surface-2);
      color: var(--text-primary);
    }

    .drawer-nav {
      display: grid;
      gap: 0.28rem;
      flex: 1;
      align-content: start;
    }

    .drawer-nav a,
    .footer-link,
    .footer-btn {
      display: flex;
      align-items: center;
      gap: 0.75rem;
      width: 100%;
      padding: 0.68rem 0.8rem;
      border: 1px solid transparent;
      border-radius: var(--radius-md);
      background: transparent;
      color: var(--text-secondary);
      text-decoration: none;
      font: inherit;
      font-size: var(--text-sm);
      font-weight: 520;
      cursor: pointer;
      transition: background var(--transition-fast), color var(--transition-fast), border-color var(--transition-fast);
    }

    .drawer-nav a:hover,
    .footer-link:hover,
    .footer-btn:hover:not(:disabled) {
      background: rgba(148, 163, 184, 0.08);
      color: var(--text-primary);
    }

    .drawer-nav a.active,
    .footer-link.active {
      border-color: rgba(56, 189, 248, 0.28);
      background: rgba(56, 189, 248, 0.12);
      color: #e0f4ff;
    }

    .nav-label {
      flex: 1;
    }

    .nav-badge {
      padding: 0.1rem 0.45rem;
      border-radius: var(--radius-pill);
      background: var(--warning-soft);
      color: var(--warning);
      font-size: 0.72rem;
      font-weight: 600;
    }

    .drawer-footer {
      display: grid;
      gap: 0.28rem;
      padding-top: 0.8rem;
      border-top: 1px solid var(--border-subtle);
    }
  `,
})
export class NavigationDrawer {
  readonly open = input(false);
  readonly pendingApprovals = input(0);
  readonly logoutBusy = input(false);
  readonly close = output<void>();
  readonly logout = output<void>();

  readonly items = FOCUS_NAV_ITEMS;
  private readonly closeBtn = viewChild<ElementRef<HTMLButtonElement>>('closeBtn');

  constructor() {
    effect(() => {
      if (this.open()) {
        queueMicrotask(() => this.closeBtn()?.nativeElement.focus());
      }
    });
  }

  @HostListener('document:keydown.escape')
  onEscape(): void {
    if (this.open()) this.close.emit();
  }
}

