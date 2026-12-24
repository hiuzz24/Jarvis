import { computed, effect, inject, Injectable, signal, TemplateRef, untracked } from '@angular/core';
import { Subject } from 'rxjs';
import { WorkspaceState } from '../../core/services/workspace-state';
import { VoiceSessionService } from '../../core/services/voice-session-service';
import { LIVING_ORB } from '../../core/design/design-tokens';
import { canHideResult, collapseToOrb, DONE_TIMEOUT, doubleEscape, Layer, orbPhase } from './orb-model';

/** Only presentation lives here. The transcript, consent, queue and composer
 * are kept mounted across every tray, pill, orb and popover transition. */
@Injectable()
export class OrbDeck {
  readonly state = inject(WorkspaceState);
  readonly voice = inject(VoiceSessionService);
  readonly open = this.state.orbPanelOpen;
  readonly controls = signal<TemplateRef<unknown> | null>(null);
  readonly status = signal<TemplateRef<unknown> | null>(null);
  readonly settings = signal(false);
  readonly sending = signal(false);
  readonly pendingConsent = signal<string | null>(null);
  readonly hasTurn = signal(false);
  readonly hasApproval = signal(false);
  readonly hasDecision = computed(() => this.hasApproval() || !!this.voice.pending() || this.pendingConsent() !== null);
  readonly taskState = computed(() => {
    const turn = this.state.latestTurn();
    if (turn && this.state.activeConversationId() && turn.status === 'WAITING_TOOL'
        && turn.errorCode && ['WAITING_USER', 'PRIVATE', 'UAC_SECURE_DESKTOP'].includes(turn.errorCode)) {
      return turn.errorCode;
    }
    const task = this.state.latestTask();
    return task && task.id === this.state.latestTurn()?.id && task.conversationId === this.state.activeConversationId()
      ? task.state : undefined;
  });
  readonly privateTask = computed(() => ['PRIVATE', 'WAITING_USER', 'UAC_SECURE_DESKTOP'].includes(this.taskState() ?? ''));
  readonly speaking = computed(() => this.state.activeSpeechJob()?.status === 'SPEAKING');
  readonly transient = signal<'result' | 'failure' | 'cancelled' | null>(null);
  readonly phase = computed(() => orbPhase({
    decision: this.hasDecision(),
    task: this.taskState(),
    running: this.speaking() || !!this.state.activeRunningTool(),
    listening: this.state.listeningActive(),
    thinking: this.sending() || this.hasTurn() || !!this.voice.progress() || this.state.chatThinking(),
    error: this.transient() === 'failure' || this.state.lastChatError() || this.state.latestSpeechJob()?.status === 'FAILED'
      || !this.state.feed.connected() || (!!this.state.selectedDevice() && !this.state.deviceOnline()),
    done: this.transient() === 'result',
  }));
  // A protected task keeps its own label and logic, but shares the amber attention palette.
  readonly palette = computed(() => {
    const phase = this.phase();
    return LIVING_ORB[phase === 'private' ? 'approval' : phase];
  });
  readonly inProgress = computed(() => ['listening', 'thinking', 'executing'].includes(this.phase()));
  readonly badge = computed(() => !this.open() && !this.speaking() && !this.privateTask() && !this.voice.pending() && !this.voice.preview() && (['thinking', 'executing'].includes(this.phase()) || this.transient() === 'cancelled'));
  readonly pinned = this.state.trayPinned;
  readonly visible = this.state.nativeVisible;
  readonly focusRequest = signal(0);
  readonly stopRequested = new Subject<void>();
  readonly typing = new Subject<void>();
  readonly manualMic = signal(false);
  readonly editing = signal(false);
  readonly resting = signal(false);
  readonly compact = computed(() => !this.open() && !this.editing() &&
    (this.hasCard() || this.resting() || collapseToOrb(this.phase(), this.editing(), this.resting())));
  readonly hasCard = computed(() => this.hasDecision() || this.privateTask() || this.inProgress() ||
    !!this.transient() || !!this.voice.preview());
  readonly layer = computed<Layer>(() => {
    if (this.open()) return 'panel';
    if (this.resting() && !this.editing()) return 'orb';
    if (this.hasCard()) return 'card';
    return this.compact() ? 'orb' : 'pill';
  });
  readonly conversationVisible = computed(() => !this.open() ||
    (!this.settings() && !this.state.historyDrawerOpen()));
  readonly autoHide = computed(() => this.visible() && canHideResult(this.phase(), this.pinned(),
    this.open() || this.editing(), this.hasDecision() || this.privateTask()));
  private lastEscape: number | null = null;

  constructor() {
    let activity = false;
    let activeTurn = '';
    let sensitive = false;
    let previous = '';
    let previousError = false;
    let previousCancelled = false;
    effect(() => {
      const turn = this.state.latestTurn();
      const failed = this.state.lastChatError();
      const cancelled = this.state.voiceCancelled();
      const busy = this.inProgress() || this.hasDecision() || this.privateTask();
      const id = [this.state.activeConversationId(), turn?.id].join('/');
      const key = id + '/' + turn?.status;
      // Never replay a historical or sensitive answer at login or on tab switches.
      if (busy) {
        activity = true;
        if (turn && ['RUNNING','WAITING_TOOL','QUEUED'].includes(turn.status)) {
          if (activeTurn !== id) sensitive = false;
          activeTurn = id;
          sensitive ||= this.privateTask();
        }
        this.transient.set(null);
      } else if (activity || (failed && !previousError && !turn?.errorCode) || (cancelled && !previousCancelled)) {
        activity = false;
        if (failed) this.transient.set('failure');
        else if (cancelled || turn?.status === 'CANCELLED') this.transient.set('cancelled');
        else if (activeTurn === id && !sensitive && turn?.status === 'SUCCEEDED') this.transient.set('result');
        activeTurn = '';
        sensitive = false;
      } else if (key !== previous) {
        this.transient.set(null);
      }
      previous = key;
      previousError = failed;
      previousCancelled = cancelled;
    });

    effect((cleanup) => {
      const transient = this.transient();
      if (!transient || transient === 'result' || transient === 'failure') return;
      const timer = setTimeout(() => {
        if (this.transient() !== transient) return;
        this.transient.set(null);
      }, DONE_TIMEOUT);
      cleanup(() => clearTimeout(timer));
    });
    effect(() => {
      if (this.state.historyDrawerOpen()) this.open.set(true);
    });
    effect(() => {
      if (!this.open()) untracked(() => this.state.toggleHistoryDrawer(false));
    });
    effect(() => {
      if (!this.state.isDesktopShell() || !this.state.owner() || !this.state.trayHost) return;
      untracked(() => this.state.trayCommand('sync'));
    });
    effect(() => {
      const tray = this.state.trayState();
      if (!tray) return;
      untracked(() => {
        this.lastEscape = null;
        switch (tray.mode) {
          case 'orb': this.showOrb(); break;
          case 'panel': this.open.set(true); this.editing.set(false); break;
          case 'pill': this.showPill(); break;
          case 'rest':
          case 'pin':
            this.fold();
            this.resting.set(true);
            break;
          case 'unpin':
            if (this.resting() && !this.hasCard()) this.dismiss();
            this.resting.set(false);
            break;
          case 'hidden':
            this.collapse();
            this.transient.set(null);
            this.manualMic.set(false);
            break;
          case 'attention': this.fold(); break;
        }
      });
    });

    // Wake once on an incoming decision. Manually hiding a pending card does
    // not repeatedly force-show it, nor does a background event grant consent.
    let lastAttention = false;
    effect(() => {
      const attention = this.hasDecision() || this.privateTask() || !!this.voice.preview();
      const ready = !!this.state.owner() && (!this.state.trayHost || !!this.state.trayState());
      if (!ready) return;
      if (attention && !lastAttention) untracked(() => {
        if (!this.visible()) {
          if (this.state.trayHost) this.state.trayCommand('attention');
          else this.visible.set(true);
        }
        if (!this.state.ambientTextDraft() || this.pendingConsent()) this.fold();
      });
      lastAttention = attention;
    });
    effect(() => {
      if (!this.state.listeningActive() && !this.voice.progress()) this.manualMic.set(false);
    });
  }

  collapse(): void {
    this.open.set(false);
    this.state.toggleHistoryDrawer(false);
  }

  fold(): void {
    this.collapse();
    this.editing.set(false);
    this.resting.set(false);
    this.lastEscape = null;
  }

  showPill(): void {
    if (!this.state.trayHost) this.visible.set(true);
    this.collapse();
    this.resting.set(false);
    this.editing.set(true);
    this.transient.set(null);
    this.focusRequest.update(n => n + 1);
  }

  showOrb(): void {
    if (!this.state.trayHost) this.visible.set(true);
    this.fold();
    this.transient.set(null);
    this.resting.set(true);
  }

  dismiss(): void {
    this.fold();
    this.transient.set(null);
    if (this.pinned()) { this.resting.set(true); return; }
    if (this.state.trayHost) this.state.trayCommand('dismiss');
    else if (this.state.isDesktopShell()) this.state.hideAmbientWindow();
    else this.visible.set(false);
  }

  blur(): void {
    this.lastEscape = null;
    // Outside clicks preserve visibility, draft and unresolved decisions.
  }

  escape(): void {
    if (this.hasDecision() || this.privateTask()) {
      // Only the focused Approval Dock resolves Enter/Esc. An unrelated input
      // or a stale approval must never approve, reject or grant trust.
      this.fold();
      return;
    }
    if (this.inProgress()) {
      const now = performance.now();
      if (doubleEscape(now, this.lastEscape)) {
        this.lastEscape = null;
        this.stopRequested.next();
        return;
      }
      this.fold();
      this.lastEscape = now;
      return;
    }
    this.dismiss();
  }

  startVoice(manual = false): void {
    if (this.state.listeningActive() || this.voice.progress()) { this.voice.cancel(); return; }
    if (this.hasDecision() || this.privateTask() || this.inProgress()) return;
    if (!this.state.selectedDeviceId()) {
      this.state.lastChatErrorMessage.set('Hãy chọn thiết bị có mic trong Cài đặt.');
      this.state.lastChatError.set(true);
      this.transient.set('failure');
      return;
    }
    this.fold();
    this.manualMic.set(manual);
    this.voice.start();
  }
}
