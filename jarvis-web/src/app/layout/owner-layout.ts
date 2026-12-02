import { DOCUMENT } from '@angular/common';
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
import { NavigationEnd, Router, RouterOutlet } from '@angular/router';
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
import { NexaCommandPaletteComponent } from './command-palette';
import { NexaOwnerHeaderComponent } from './owner-header';
import { NexaOwnerSidebarComponent } from './owner-sidebar';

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
    NexaCommandPaletteComponent,
    NexaOwnerHeaderComponent,
    NexaOwnerSidebarComponent,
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
        <nexa-owner-sidebar
          [railMode]="isSidebarRailMode()"
          [overlayOpen]="overlayDrawerOpen()"
          [mobile]="isMobile()"
          [settingsRoute]="isSettingsRoute()"
          [workspaceRoute]="isWorkspaceRoute()"
          [aiState]="state.aiState()"
          [reducedMotion]="state.reducedMotion()"
          [conversations]="filteredConversations()"
          [hasAnyConversations]="state.conversations().length > 0"
          [activeConversationId]="state.activeConversationId()"
          [deletingId]="deletingId()"
          [searchQuery]="searchQuery()"
          [colorModeLabel]="colorModeButtonLabel()"
          [connectionStatus]="connectionStatus()"
          (toggleSidebar)="toggleSidebar()"
          (closeDrawer)="closeDrawer()"
          (newConversation)="startNewConversation()"
          (openPalette)="openPalette()"
          (searchChange)="searchQuery.set($event)"
          (selectConversation)="selectConversation($event)"
          (deleteConversation)="deleteConversation($event)"
          (toggleColorMode)="state.toggleColorMode()"
          (retryFeed)="retryFeed()" />

        <div class="nx-main">
          <nexa-owner-header
            [mobile]="isMobile()"
            [overlayOpen]="overlayDrawerOpen()"
            [workspaceRoute]="isWorkspaceRoute()"
            [title]="headerContextTitle()"
            [modelLabel]="currentModelLabel()"
            [pendingApprovalsCount]="state.pendingApprovalsCount()"
            (toggleMobileDrawer)="toggleMobileDrawer()"
            (openPalette)="openPalette()"
            (activateAmbient)="activateAmbient()" />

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

    .nx-main {
      flex: 1;
      min-width: 0;
      min-height: 0;
      display: flex;
      flex-direction: column;
    }

    .sentient-stage {
      flex: 1;
      min-width: 0;
      min-height: 0;
      display: flex;
      flex-direction: column;
      overflow: hidden;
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
