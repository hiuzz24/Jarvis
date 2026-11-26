import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  effect,
  inject,
  OnDestroy,
  OnInit,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { filter } from 'rxjs';

import { VoiceSessionService } from '../core/services/voice-session-service';
import { DeviceFeed } from '../core/services/device-feed';
import { WorkspaceState } from '../core/services/workspace-state';
import { JarvisIcon } from '../shared/icon';
import { NexaSilkEntityComponent } from '../shared/silk-entity';

@Component({
  selector: 'jarvis-owner-layout',
  host:{'[attr.data-assistant-phase]':'state.assistantPhase()'},
  imports: [RouterLink, RouterOutlet, JarvisIcon, NexaSilkEntityComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (isAmbientRoute()) {
      <div class="ambient-shell" [class.browser-stage]="!state.isDesktopShell()">
        <router-outlet />
      </div>
    } @else {
      <div class="sentient-shell">
        <!-- Minimal 56px Header: strictly History, NEXA brandmark, New Chat, Voice/Ambient, Settings -->
        <header class="sentient-header" aria-label="Điều hướng chính NEXA">
          <div class="head-left">
            @if (isWorkspaceRoute()) {
              <button
                id="history-drawer-btn"
                type="button"
                class="nx-icon-btn"
                (click)="state.toggleHistoryDrawer()"
                [attr.aria-expanded]="state.historyDrawerOpen()"
                aria-label="Lịch sử hội thoại"
                title="Lịch sử hội thoại">
                <jarvis-icon name="menu" [size]="17" />
              </button>
            } @else {
              <a
                routerLink="/"
                class="nx-icon-btn"
                aria-label="Quay lại Workspace"
                title="Quay lại Workspace">
                <jarvis-icon name="chevron-left" [size]="17" />
              </a>
            }

            <a routerLink="/" class="brand-mark" aria-label="NEXA SENTIENT">
              <nexa-silk-entity
                size="xs"
                [state]="state.aiState()"
                [reduced]="state.reducedMotion()" />
              <span class="wordmark">NEXA</span>
            </a>
          </div>

          <div class="head-right">
            @if (state.pendingApprovalsCount() > 0 && !isWorkspaceRoute()) {
              <a routerLink="/" class="approval-alert" title="Có yêu cầu đang chờ xác nhận">
                <jarvis-icon name="shield" [size]="14" />
                <span>Chờ xác nhận</span>
              </a>
            }

            <button
              id="new-chat-btn"
              type="button"
              class="nx-icon-btn"
              (click)="startNewConversation()"
              aria-label="Cuộc trò chuyện mới"
              title="Cuộc trò chuyện mới">
              <jarvis-icon name="plus" [size]="17" />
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

            <a
              id="open-settings-btn"
              routerLink="/settings"
              class="nx-icon-btn"
              [class.active-route]="isSettingsRoute()"
              aria-label="Cài đặt NEXA"
              title="Cài đặt">
              <jarvis-icon name="settings" [size]="17" />
            </a>
          </div>
        </header>

        <div class="sentient-stage">
          <router-outlet />
        </div>
      </div>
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
      background:
        radial-gradient(circle at 50% 78%, rgba(169, 154, 245, 0.1), transparent 46%),
        radial-gradient(circle at 50% 24%, rgba(144, 209, 223, 0.05), transparent 52%),
        var(--nx-canvas);
      align-items: flex-end;
      padding-bottom: 3rem;
    }

    .sentient-shell {
      min-height: 100dvh;
      height: 100dvh;
      width: 100%;
      display: flex;
      flex-direction: column;
      background: radial-gradient(circle at 50% 0%, rgba(169, 154, 245, 0.045), transparent 55%), var(--nx-canvas);
      overflow: hidden;
    }

    .sentient-header {
      height: 56px;
      flex-shrink: 0;
      padding: 0 1.25rem;
      display: flex;
      align-items: center;
      justify-content: space-between;
      border-bottom: 1px solid var(--nx-border-faint);
      background: rgba(14, 16, 23, 0.72);
      backdrop-filter: blur(20px);
      z-index: 20;
    }

    .head-left,
    .head-right {
      display: flex;
      align-items: center;
      gap: 0.55rem;
    }

    .brand-mark {
      display: inline-flex;
      align-items: center;
      gap: 0.45rem;
      text-decoration: none;
      color: var(--nx-text);
      padding: 0.2rem 0.35rem;
      border-radius: 0.5rem;
    }

    .wordmark {
      font-family: var(--nx-font-display);
      font-size: 0.75rem;
      font-weight: 600;
      letter-spacing: 0.14em;
      text-transform: uppercase;
    }

    .active-route {
      background: rgba(255, 255, 255, 0.09);
      color: var(--nx-primary);
    }

    .approval-alert {
      display: inline-flex;
      align-items: center;
      gap: 0.35rem;
      padding: 0.3rem 0.65rem;
      border-radius: 9999px;
      background: var(--nx-warning-soft);
      border: 1px solid rgba(251, 191, 36, 0.34);
      color: #fde68a;
      font-size: 0.74rem;
      font-weight: 520;
      text-decoration: none;
    }

    .sentient-stage {
      flex: 1;
      min-height: 0;
      display: flex;
      flex-direction: column;
    }
  `,
})
export class OwnerLayout implements OnInit, OnDestroy {
  private readonly feed = inject(DeviceFeed);
  private readonly router = inject(Router);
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
      if (typeof document !== 'undefined') {
        const useTransparent = this.isAmbientRoute() && this.state.isDesktopShell();
        document.documentElement.dataset['surface'] = useTransparent ? 'ambient' : 'workspace';
      }
    });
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
    this.feed.disconnect();
  }

  startNewConversation(): void {
    this.state.setActiveConversation(null);
    this.state.dismissAmbientOutcome(null);
    if (!this.isWorkspaceRoute()) {
      void this.router.navigate(['/']);
    }
  }

  activateAmbient(): void {
    this.voice.start();
  }
}
