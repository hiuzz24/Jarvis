import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  HostListener,
  inject,
  OnDestroy,
  OnInit,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { filter, finalize } from 'rxjs';

import { AuthService, requestError } from '../core/services/auth-service';
import { DeviceFeed } from '../core/services/device-feed';
import { WorkspaceState } from '../core/services/workspace-state';
import { JarvisIcon } from '../shared/icon';
import { ConnectionStatusPopover } from './connection-status-popover';
import { NavigationDrawer } from './navigation-drawer';

@Component({
  selector: 'jarvis-owner-layout',
  imports: [RouterLink, RouterOutlet, JarvisIcon, NavigationDrawer, ConnectionStatusPopover],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="focus-shell">
      <header class="focus-header" aria-label="Thanh đầu trang">
        <div class="header-left">
          <button
            #navBtn
            id="nav-menu-btn"
            type="button"
            class="menu-btn"
            (click)="toggleNav(true)"
            aria-label="Mở menu điều hướng"
            [attr.aria-expanded]="navOpen()"
            aria-controls="jarvis-nav-drawer">
            <jarvis-icon name="menu" [size]="18" />
          </button>

          <a routerLink="/" class="top-brand" aria-label="NEXA Trợ lý AI">
            <span class="brand-pulse" [attr.data-state]="state.aiState()" aria-hidden="true"></span>
            <strong>NEXA</strong>
          </a>
        </div>

        <div class="header-right">
          @if (state.pendingApprovalsCount() > 0 && !onHome()) {
            <a routerLink="/history" class="header-action-alert">
              <jarvis-icon name="shield" [size]="14" />
              <span>{{ state.pendingApprovalsCount() }} chờ xác nhận</span>
            </a>
          }

          @if (onHome()) {
            <button
              #convBtn
              id="conv-drawer-toggle"
              type="button"
              class="header-pill"
              [class.active]="state.conversationDrawerOpen()"
              (click)="state.toggleConversationDrawer()"
              [attr.aria-expanded]="state.conversationDrawerOpen()">
              <jarvis-icon name="panel-right" [size]="15" />
              <span>Hội thoại</span>
            </button>
          }

          <button
            #statusBtn
            id="status-popover-btn"
            type="button"
            class="header-pill status-trigger"
            [attr.data-tone]="statusTone()"
            (click)="toggleStatus()"
            [attr.aria-expanded]="statusOpen()"
            aria-label="Trạng thái kết nối NEXA">
            <span class="status-dot" aria-hidden="true"></span>
            <span>{{ consolidatedLabel() }}</span>
          </button>

          <div class="account-wrap">
            <button
              #accountBtn
              id="owner-menu-btn"
              type="button"
              class="avatar-btn"
              (click)="accountOpen.set(!accountOpen())"
              [attr.aria-expanded]="accountOpen()"
              [attr.aria-label]="state.owner()?.username ? 'Tài khoản ' + state.owner()!.username : 'Menu tài khoản'">
              <jarvis-icon name="user" [size]="16" />
            </button>

            @if (accountOpen()) {
              <div class="account-backdrop" (click)="accountOpen.set(false)" aria-hidden="true"></div>
              <div class="account-menu" role="menu" aria-label="Tài khoản và tùy chọn">
                @if (state.owner(); as owner) {
                  <div class="account-head">{{ owner.username }}</div>
                }
                <a routerLink="/settings" role="menuitem" (click)="accountOpen.set(false)">
                  <jarvis-icon name="settings" [size]="15" />
                  <span>Cài đặt</span>
                </a>
                <a routerLink="/devices" role="menuitem" (click)="accountOpen.set(false)">
                  <jarvis-icon name="devices" [size]="15" />
                  <span>Thiết bị Agent</span>
                </a>
                <button type="button" role="menuitem" (click)="logout()" [disabled]="busy()">
                  <jarvis-icon name="logout" [size]="15" />
                  <span>{{ busy() ? 'Đang thoát…' : 'Đăng xuất' }}</span>
                </button>
              </div>
            }
          </div>
        </div>
      </header>

      @if (error()) {
        <div class="top-error" role="alert">{{ error() }}</div>
      }

      <div class="stage-area" [class.home-stage]="onHome()">
        <router-outlet />
      </div>

      <jarvis-navigation-drawer
        [open]="navOpen()"
        [pendingApprovals]="state.pendingApprovalsCount()"
        [logoutBusy]="busy()"
        (close)="closeNav(true)"
        (logout)="logout()" />

      <jarvis-connection-status-popover
        [open]="statusOpen()"
        (close)="closeStatus(true)" />
    </div>
  `,
  styles: `
    .focus-shell {
      display: flex;
      flex-direction: column;
      min-height: 100vh;
      width: 100%;
      background: var(--bg-canvas);
    }

    .focus-header {
      position: sticky;
      top: 0;
      z-index: 25;
      height: 56px;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
      padding: 0 1.25rem;
      background: rgba(8, 12, 22, 0.72);
      backdrop-filter: blur(10px);
    }

    .header-left,
    .header-right {
      display: flex;
      align-items: center;
      gap: 0.65rem;
    }

    .menu-btn,
    .avatar-btn {
      width: 36px;
      height: 36px;
      display: grid;
      place-items: center;
      border-radius: var(--radius-pill);
      border: 1px solid transparent;
      background: transparent;
      color: var(--text-secondary);
      cursor: pointer;
      transition: background var(--transition-fast), color var(--transition-fast), border-color var(--transition-fast);
    }

    .menu-btn:hover,
    .avatar-btn:hover {
      background: rgba(148, 163, 184, 0.1);
      color: var(--text-primary);
    }

    .top-brand {
      display: inline-flex;
      align-items: center;
      gap: 0.5rem;
      text-decoration: none;
      color: var(--text-primary);
      letter-spacing: 0.14em;
      font-size: 0.92rem;
    }

    .brand-pulse {
      width: 8px;
      height: 8px;
      border-radius: 50%;
      background: var(--accent-primary);
      box-shadow: 0 0 8px rgba(56, 189, 248, 0.5);
    }

    .brand-pulse[data-state='executing'] { background: #2dd4bf; }
    .brand-pulse[data-state='speaking'] { background: var(--accent-secondary); }
    .brand-pulse[data-state='offline'] { background: var(--warning); box-shadow: none; }
    .brand-pulse[data-state='error'] { background: var(--danger); box-shadow: none; }

    .header-pill,
    .header-action-alert {
      display: inline-flex;
      align-items: center;
      gap: 0.42rem;
      padding: 0.36rem 0.78rem;
      border-radius: var(--radius-pill);
      border: 1px solid rgba(148, 163, 184, 0.14);
      background: rgba(15, 23, 42, 0.58);
      color: var(--text-secondary);
      font: inherit;
      font-size: var(--text-xs);
      font-weight: 560;
      text-decoration: none;
      cursor: pointer;
      transition: border-color var(--transition-fast), color var(--transition-fast), background var(--transition-fast);
    }

    .header-pill:hover {
      border-color: rgba(148, 163, 184, 0.28);
      color: var(--text-primary);
      background: rgba(24, 34, 54, 0.75);
    }

    .header-pill.active {
      border-color: rgba(56, 189, 248, 0.36);
      background: rgba(56, 189, 248, 0.12);
      color: #e0f4ff;
    }

    .status-dot {
      width: 7px;
      height: 7px;
      border-radius: 50%;
      background: #34d399;
    }

    .status-trigger[data-tone='active'] .status-dot {
      background: var(--accent-primary);
    }

    .status-trigger[data-tone='warn'] {
      border-color: rgba(251, 191, 36, 0.34);
      color: #fde68a;
    }
    .status-trigger[data-tone='warn'] .status-dot {
      background: var(--warning);
    }

    .status-trigger[data-tone='error'] {
      border-color: rgba(248, 113, 113, 0.34);
      color: #fecaca;
    }
    .status-trigger[data-tone='error'] .status-dot {
      background: var(--danger);
    }

    .header-action-alert {
      border-color: rgba(251, 191, 36, 0.38);
      background: var(--warning-soft);
      color: #fde68a;
    }

    .account-wrap {
      position: relative;
    }

    .account-backdrop {
      position: fixed;
      inset: 0;
      z-index: 35;
    }

    .account-menu {
      position: absolute;
      top: calc(100% + 6px);
      right: 0;
      min-width: 185px;
      z-index: 40;
      display: grid;
      gap: 0.2rem;
      padding: 0.45rem;
      border-radius: var(--radius-md);
      border: 1px solid rgba(148, 163, 184, 0.16);
      background: rgba(12, 18, 32, 0.98);
      box-shadow: 0 16px 40px rgba(0, 0, 0, 0.55);
    }

    .account-head {
      padding: 0.38rem 0.6rem;
      font-size: var(--text-xs);
      font-weight: 600;
      color: var(--text-muted);
      border-bottom: 1px solid rgba(148, 163, 184, 0.08);
      margin-bottom: 0.15rem;
    }

    .account-menu a,
    .account-menu button {
      display: flex;
      align-items: center;
      gap: 0.55rem;
      padding: 0.48rem 0.6rem;
      border-radius: var(--radius-sm);
      border: none;
      background: transparent;
      color: var(--text-secondary);
      text-decoration: none;
      font: inherit;
      font-size: var(--text-xs);
      cursor: pointer;
      text-align: left;
    }

    .account-menu a:hover,
    .account-menu button:hover:not(:disabled) {
      background: rgba(148, 163, 184, 0.1);
      color: var(--text-primary);
    }

    .top-error {
      margin: 0.4rem 1.25rem 0;
      padding: 0.65rem 0.9rem;
      border: 1px solid rgba(248, 113, 113, 0.36);
      border-radius: var(--radius-md);
      background: var(--danger-soft);
      color: #fecaca;
      font-size: var(--text-xs);
    }

    .stage-area {
      flex: 1;
      min-width: 0;
      min-height: 0;
      padding: 1.15rem 1.5rem 2rem;
    }

    .stage-area.home-stage {
      padding: 0;
      display: flex;
      flex-direction: column;
    }
  `,
})
export class OwnerLayout implements OnInit, OnDestroy {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  readonly feed = inject(DeviceFeed);
  readonly state = inject(WorkspaceState);

  private readonly navBtn = viewChild<ElementRef<HTMLButtonElement>>('navBtn');
  private readonly statusBtn = viewChild<ElementRef<HTMLButtonElement>>('statusBtn');
  private readonly convBtn = viewChild<ElementRef<HTMLButtonElement>>('convBtn');
  private prevConvOpen = false;

  readonly navOpen = signal(false);
  readonly statusOpen = signal(false);
  readonly accountOpen = signal(false);
  readonly currentPath = signal(this.router.url);
  readonly busy = signal(false);
  readonly error = signal('');

  readonly onHome = computed(() => {
    const clean = this.currentPath().split('?')[0].split('#')[0];
    return clean === '' || clean === '/';
  });

  readonly statusTone = computed<'ok' | 'active' | 'warn' | 'error'>(() => {
    const s = this.state.aiState();
    if (s === 'error') return 'error';
    if (!this.feed.connected() || (this.state.selectedDevice() && this.state.selectedDevice()?.status !== 'ONLINE')) {
      return 'warn';
    }
    if (!this.state.devices().length) return 'warn';
    if (s === 'speaking' || s === 'executing' || s === 'thinking') return 'active';
    return 'ok';
  });

  readonly consolidatedLabel = computed(() => {
    if (!this.feed.connected()) return 'Đang kết nối lại';
    const dev = this.state.selectedDevice();
    if (!dev) return 'Chưa ghép nối Agent';
    if (dev.status !== 'ONLINE') return 'Agent ngoại tuyến';
    const s = this.state.aiState();
    if (s === 'speaking') return 'Đang nói';
    if (s === 'executing') return 'Đang thực thi';
    if (s === 'thinking') return 'Đang xử lý';
    if (s === 'error') return 'Cần chú ý';
    return 'Sẵn sàng';
  });

  constructor() {
    this.router.events
      .pipe(
        filter((e): e is NavigationEnd => e instanceof NavigationEnd),
        takeUntilDestroyed(this.destroy),
      )
      .subscribe((e) => {
        this.currentPath.set(e.urlAfterRedirects);
        this.navOpen.set(false);
        this.statusOpen.set(false);
        this.accountOpen.set(false);
      });

    effect(() => {
      const open = this.state.conversationDrawerOpen();
      if (this.prevConvOpen && !open) {
        queueMicrotask(() => {
          if (document.activeElement === document.body) {
            this.convBtn()?.nativeElement.focus();
          }
        });
      }
      this.prevConvOpen = open;
    });
  }

  ngOnInit(): void {
    this.feed.connect();
    this.state.initSession(this.destroy);
  }

  ngOnDestroy(): void {
    this.feed.disconnect();
    this.state.clearSession();
  }

  toggleNav(open: boolean): void {
    this.statusOpen.set(false);
    this.accountOpen.set(false);
    this.navOpen.set(open);
  }

  closeNav(restoreFocus = false): void {
    this.navOpen.set(false);
    if (restoreFocus) queueMicrotask(() => this.navBtn()?.nativeElement.focus());
  }

  toggleStatus(): void {
    this.navOpen.set(false);
    this.accountOpen.set(false);
    this.statusOpen.update((v) => !v);
  }

  closeStatus(restoreFocus = false): void {
    this.statusOpen.set(false);
    if (restoreFocus) queueMicrotask(() => this.statusBtn()?.nativeElement.focus());
  }

  @HostListener('document:keydown.escape')
  onGlobalEscape(): void {
    if (this.accountOpen()) this.accountOpen.set(false);
  }

  logout(): void {
    this.busy.set(true);
    this.error.set('');
    this.auth
      .logout()
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: () => {
          this.navOpen.set(false);
          this.feed.disconnect();
          this.state.clearSession();
          void this.router.navigate(['/login']);
        },
        error: (error: unknown) => this.error.set(requestError(error, 'Không thể đăng xuất.')),
      });
  }
}
