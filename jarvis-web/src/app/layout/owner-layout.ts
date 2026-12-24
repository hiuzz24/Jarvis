import { DOCUMENT } from '@angular/common';
import {
  afterRenderEffect,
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
import { formatDocumentTitle, SETTINGS_SECTIONS } from '../core/navigation/nexa-routes';
import { ChatService } from '../core/services/chat-service';
import { DeviceFeed } from '../core/services/device-feed';
import { VoiceSessionService } from '../core/services/voice-session-service';
import { WorkspaceState } from '../core/services/workspace-state';
import { OrbDeck } from '../features/ambient/ambient';
import { AmbientShellComponent } from '../features/ambient/ambient-shell';
import { NexaCommandPaletteComponent } from './command-palette';
import { NexaOwnerHeaderComponent } from './owner-header';
import { NexaHistorySheetComponent } from './history-sheet';

@Component({
  selector: 'jarvis-owner-layout',
  host: { '[attr.data-assistant-phase]': 'state.assistantPhase()' },
  providers: [OrbDeck],
  imports: [
    AmbientShellComponent,
    NexaCommandPaletteComponent,
    NexaOwnerHeaderComponent,
    NexaHistorySheetComponent,
    RouterOutlet,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <nexa-ambient-shell class="ambient-shell">
      @if (deck.open()) {
          <nexa-owner-header
            [settingsSection]="url().split('/')[2] || ''"
            [pending]="state.pendingApprovalsCount()"
            (collapse)="deck.collapse()"
            (openChat)="openChat()"
            [historyOpen]="state.historyDrawerOpen()"
            [title]="activeConversationTitle()"
            [connectionStatus]="connectionStatus()"
            (openHistory)="state.toggleHistoryDrawer(true)"
            (retryFeed)="retryFeed()"
            (closeHistory)="closeDrawer()" />
      }
      <router-outlet />
      @if (state.historyDrawerOpen() && deck.open()) {
        <nexa-history-sheet
          [conversations]="filteredConversations()"
          [pendingApprovalsCount]="state.pendingApprovalsCount()"
          [hasAnyConversations]="state.conversations().length > 0"
          [activeConversationId]="state.activeConversationId()"
          [deletingId]="deletingId()"
          [searchQuery]="searchQuery()"
          [colorModeLabel]="colorModeButtonLabel()"
          [connectionStatus]="connectionStatus()"
          (closeDrawer)="openChat()"
          (newConversation)="startNewConversation()"
          (searchChange)="searchQuery.set($event)"
          (selectConversation)="selectConversation($event)"
          (deleteConversation)="deleteConversation($event)"
          (toggleColorMode)="state.toggleColorMode()"
          (retryFeed)="retryFeed()" />
      }

      <nexa-command-palette
        [open]="paletteOpen()"
        [items]="paletteItems()"
        (close)="paletteOpen.set(false)"
        (selectItem)="executePaletteItem($event)" />
    </nexa-ambient-shell>
  `,
})
export class OwnerLayout implements OnInit, OnDestroy {
  private readonly feed = inject(DeviceFeed);
  private readonly chatApi = inject(ChatService);
  readonly deck = inject(OrbDeck);
  private readonly router = inject(Router);
  private readonly doc = inject(DOCUMENT);
  private readonly destroyRef = inject(DestroyRef);
  readonly voice = inject(VoiceSessionService);
  readonly state = inject(WorkspaceState);

  private readonly navListener = (event: Event) => {
    const detail = (event as CustomEvent<string>).detail;
    if (typeof detail === 'string' && detail.startsWith('/')) {
      this.deck.open.set(true);
      this.closeDrawer();
      void this.router.navigateByUrl(detail);
    }
  };

  readonly url = signal(this.router.url);
  readonly searchQuery = signal('');
  readonly deletingId = signal<string | null>(null);
  readonly paletteOpen = signal(false);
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

  constructor() {
    this.router.events
      .pipe(
        filter((e): e is NavigationEnd => e instanceof NavigationEnd),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((e) => {
        this.url.set(e.urlAfterRedirects);
        this.state.historyDrawerOpen.set(false);
        this.deck.settings.set(e.urlAfterRedirects.startsWith('/settings/'));
        if (this.deck.settings()) this.deck.open.set(true);
      });

    // Native dialogs stay in the top layer even if a parent folds. Suspend them
    // without accepting an action or destroying a partially edited form.
    let suspended: HTMLDialogElement | null = null;
    afterRenderEffect(() => {
      if (!this.deck.open()) {
        const dialog = this.doc.querySelector<HTMLDialogElement>('dialog[open]');
        if (dialog) {
          suspended = dialog;
          dialog.close();
        }
      } else if (suspended) {
        if (suspended.isConnected && !suspended.open && !suspended.closest('[hidden]')) {
          suspended.showModal();
        }
        suspended = null;
      }
    });

    // Update browser document title when approvals wait for owner
    effect(() => {
      if (this.doc) {
        this.doc.title = formatDocumentTitle(this.state.pendingApprovalsCount());
      }
    });

  }

  openChat(): void {
    this.closeDrawer();
    if (!this.isWorkspaceRoute()) void this.router.navigateByUrl('/');
  }

  @HostListener('window:nexa-show-orb')
  showOrb(): void { this.deck.showOrb(); }

  @HostListener('window:blur')
  blur(): void {
    if (this.doc.querySelector('dialog[open]')) return;
    this.paletteOpen.set(false);
    this.deck.blur();
  }

  isWorkspaceRoute(): boolean {
    const u = this.url().split('?')[0];
    return u === '/' || u === '/chat';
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
      this.deck.collapse();
    }
    this.feed.disconnect();
  }

  @HostListener('document:keydown', ['$event'])
  onGlobalKeyDown(event: KeyboardEvent): void {
    if (event.defaultPrevented || event.isComposing || event.keyCode === 229 || event.repeat) return;
    if (this.doc.querySelector('dialog[open]')) return;
    if (event.altKey && !event.ctrlKey && !event.metaKey && !event.shiftKey &&
        event.code === 'Space') {
      event.preventDefault();
      if (this.state.trayHost) return; // Native hotkey owns Desktop visibility.
      this.deck.visible.set(true);
      this.deck.open.set(true);
      return;
    }
    if (event.ctrlKey && !event.altKey && !event.metaKey && !event.shiftKey &&
        (event.code === 'Space' || event.key === ' ')) {
      event.preventDefault();
      if (this.state.trayHost) return;
      if (this.deck.visible()) { this.deck.fold(); this.deck.visible.set(false); }
      else this.deck.showOrb();
      return;
    }
    if (!this.deck.visible()) return;
    if (event.key === 'Escape' && !event.ctrlKey && !event.shiftKey && !event.metaKey && !event.altKey) {
      event.preventDefault();
      if (this.paletteOpen()) this.paletteOpen.set(false);
      else this.deck.escape();
      return;
    }

    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      this.deck.open.set(true);
      this.paletteOpen.update((v) => !v);
      return;
    }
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
    this.deck.startVoice();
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
