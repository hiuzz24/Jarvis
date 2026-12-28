import { hasRecoveryCode } from '../../shared/recovery';
import { isNativePlaybackWarning, turnError } from '../models/turn-error';
import { DOCUMENT } from '@angular/common';
import { computed, DestroyRef, effect, inject, Injectable, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { catchError, of } from 'rxjs';

import { ToolRequest } from '../models/tool';
import { toolName } from '../models/tool-vi';
import {
  CursorSpeed,
  DockPosition,
  normalizeCursorSpeed,
  normalizeDockPosition,
} from '../skydive/skydive-model';
import { applyProjection, type CoordinatorProjection } from '../skydive/skydive-projection';
import {
  AMBIENT_POS_MIGRATION_VERSION,
  AmbientPosition,
  buildDesktopPreferencesPayload,
  DEFAULT_KEEP_RUNNING_ON_CLOSE,
  mergeDesktopPreferences,
  effectiveAmbientPosition,
  normalizeAmbientPosition,
  resolveInitialAmbientPosition,
  parseStoredBoolean,
  readStorageFlagSafe,
  RemoteDesktopPreferenceSnapshot,
  removeStorageFlagSafe,

  shouldOpenAmbientOnHide,
  STORAGE_AMBIENT_POS_VERSION,
  STORAGE_BG_NOTICE_PENDING,
  STORAGE_BG_NOTICE_SEEN,
  STORAGE_KEEP_RUNNING,
  writeStorageFlagSafe,
} from '../desktop/desktop-behavior-model';
import { AuthService, Owner } from './auth-service';
import { ChatModel, ChatService, Conversation, DesktopExecutionMode, ProviderStatus, TaskView, Turn } from './chat-service';
import { DeviceFeed } from './device-feed';
import { assistantPhase } from '../models/assistant-phase';
import { CloudConsentService } from './cloud-consent-service';
import { SpeechJob, SpeechService, VoiceSettings } from './speech-service';

export type { AmbientPosition } from '../desktop/desktop-behavior-model';

export type SentientMode = 'workspace' | 'ambient';
export type AmbientVisualState =
  | 'idle'
  | 'listening'
  | 'thinking'
  | 'executing'
  | 'speaking'
  | 'completion'
  | 'partial'
  | 'waiting_approval'
  | 'error'
  | 'offline';

export type ThemeVariant = 'ethereal' | 'humanized' | 'monochrome';
export type ColorModePreference = 'dark' | 'light' | 'system';
export type MotionPreference = 'auto' | 'high' | 'reduced';

export interface DesktopPreferences {
  theme: ThemeVariant;
  motion: MotionPreference;
  ambientPosition: AmbientPosition;
  alwaysListeningOptIn: boolean;
  backgroundOperation: boolean;
  keepRunning?: boolean;
}

export interface BuildMeta {
  application: string;
  brand: string;
  version: string;
  buildId: string;
  builtAt: string;
  indexSha256?: string;
  mainJs?: string;
  stylesCss?: string;
  multiWindow?: boolean;
}

const STORAGE_THEME = 'nexa.sentient.theme';
const STORAGE_COLOR_MODE = 'nexa.sentient.colorMode';
const STORAGE_MOTION = 'nexa.sentient.motion';
const STORAGE_AMBIENT_POS = 'nexa.sentient.ambientPosition';
const STORAGE_ALWAYS_LISTEN = 'nexa.sentient.alwaysListeningOptIn';
const STORAGE_DEVICE = 'jarvis.ui.preferredDevice';
const STORAGE_CONV = 'nexa.sentient.activeConversationId';
const STORAGE_MODEL = 'nexa.sentient.selectedModel';
const STORAGE_EXECUTION_MODE = 'nexa.sentient.executionMode';
const STORAGE_DOCK_POSITION = 'nexa.skydive.dockPosition';
const STORAGE_CURSOR_SPEED = 'nexa.skydive.cursorSpeed';
const STORAGE_LOCAL_VAD = 'nexa.skydive.localVadEnabled';
const STORAGE_BG_NO_FOCUS = 'nexa.skydive.backgroundNoFocus';

export function normalizeExecutionMode(raw: string | null | undefined): DesktopExecutionMode {
  if (raw === 'GUIDE' || raw === 'BACKGROUND' || raw === 'DRIVE') return raw;
  return 'BACKGROUND';
}

function readStorage(key: string): string | null {
  return readStorageFlagSafe(typeof localStorage !== 'undefined' ? localStorage : null, key);
}

function writeStorage(key: string, value: string): void {
  writeStorageFlagSafe(typeof localStorage !== 'undefined' ? localStorage : null, key, value);
}

function removeStorage(key: string): void {
  removeStorageFlagSafe(typeof localStorage !== 'undefined' ? localStorage : null, key);
}

function normalizeTheme(raw: string | null): ThemeVariant {
  if (raw === 'humanized' || raw === 'monochrome' || raw === 'ethereal') return raw;
  return 'ethereal';
}

function normalizeColorMode(raw: string | null): ColorModePreference {
  if (raw === 'light' || raw === 'system' || raw === 'dark') return raw;
  return 'dark';
}

function normalizeMotion(raw: string | null): MotionPreference {
  if (raw === 'high' || raw === 'reduced' || raw === 'auto') return raw;
  return 'auto';
}


@Injectable({ providedIn: 'root' })
export class WorkspaceState {
  private readonly auth = inject(AuthService);
  private readonly chat = inject(ChatService);
  private lastNexaUiRequest: string | null = null;
  private executionModeRevision = 0;
  private readonly speech = inject(SpeechService);
  private readonly doc = inject(DOCUMENT);
  private readonly router = inject(Router);
  readonly feed = inject(DeviceFeed);

  readonly owner = signal<Owner | null>(null);
  readonly chosenDeviceId = signal(readStorage(STORAGE_DEVICE) ?? '');
  readonly providers = signal<ProviderStatus[]>([]);
  readonly defaultModel = signal<string>('deepseek-flash');

  // Shared context across Ambient and Workspace
  readonly conversations = signal<Conversation[]>([]);
  readonly activeConversationId = signal<string | null>(readStorage(STORAGE_CONV));
  readonly turns = signal<Turn[]>([]);
  readonly selectedModel = signal<ChatModel>('deepseek-flash');
  readonly executionMode = signal<DesktopExecutionMode>(normalizeExecutionMode(readStorage(STORAGE_EXECUTION_MODE)));
  readonly latestTask = signal<TaskView | null>(null);

  readonly speechConfigured = signal(false);
  readonly speechVoices = signal<{ id: string; name: string }[]>([]);
  readonly voiceSettings = signal<VoiceSettings | null>(null);
  readonly speechJobs = signal<SpeechJob[]>([]);

  // Set before document creation by the native host; not an authentication claim.
  readonly orbHost = (window as Window & { __nexaOrbHost?: boolean }).__nexaOrbHost === true;
  readonly overlayHost = (window as Window & { __nexaOverlayHost?: boolean }).__nexaOverlayHost === true;
  readonly orbPanelOpen = signal(false);
  readonly trayHost = (window as Window & { __nexaTrayHost?: boolean }).__nexaTrayHost === true;
  readonly nativeVisible = signal(!this.trayHost);
  readonly trayPinned = signal(false);
  readonly localOrbMeter = signal(false);
  readonly trayState = signal<{ mode: string; rev: number } | null>(null);
  private frameQueue: Promise<void> = Promise.resolve();
  private frameVersion = 0;
  readonly voiceCancelled=signal(false);
  readonly assistantPhase=computed(()=>assistantPhase({visible:!this.isDesktopShell()||this.nativeVisible(),connected:this.feed.connected(),listening:this.listeningActive(),thinking:this.chatThinking(),waitingApproval:!!this.pendingApprovalRaw(),executing:!!this.activeRunningTool(),playbackStarted:this.activeSpeechJob()?.status==='SPEAKING',cancelled:this.voiceCancelled(),failed:this.lastChatError(),partial:this.latestTurnIsPartial(),completed:this.latestTurn()?.status==='SUCCEEDED'}));
  readonly chatThinking = signal(false);
  readonly lastChatError = signal(false);
  readonly lastChatErrorMessage = signal('');
  readonly listeningActive = signal(false);
  /** Real microphone / speech analyzer level in [0..1] only; null when no live audio stream exists. */
  readonly audioLevel = signal<number | null>(null);
  readonly liveTranscript = signal('');

  readonly historyDrawerOpen = signal(false);
  readonly dismissalOutcomeTurnId = signal<string | null>(null);
  readonly ambientTextDraft = signal('');

  readonly isDesktopShell = signal(false);
  readonly supportsAmbientDrag = signal(false);
  readonly buildMeta = signal<BuildMeta | null>(null);
  private desktopToken = '';

  readonly themeVariant = signal<ThemeVariant>(normalizeTheme(readStorage(STORAGE_THEME)));
  readonly colorModePreference = signal<ColorModePreference>(
    normalizeColorMode(readStorage(STORAGE_COLOR_MODE)),
  );
  readonly motionPreference = signal<MotionPreference>(normalizeMotion(readStorage(STORAGE_MOTION)));
  readonly ambientPosition = signal<AmbientPosition>(this.orbHost
    ? resolveInitialAmbientPosition(readStorage(STORAGE_AMBIENT_POS), readStorage(STORAGE_AMBIENT_POS_VERSION)).position
    : effectiveAmbientPosition(normalizeAmbientPosition(readStorage(STORAGE_AMBIENT_POS)), false));
  readonly keepRunningOnClose = signal<boolean>(
    parseStoredBoolean(readStorage(STORAGE_KEEP_RUNNING), DEFAULT_KEEP_RUNNING_ON_CLOSE),
  );
  readonly backgroundOperation = computed(() => this.keepRunningOnClose());
  readonly backgroundNoticePending = signal<boolean>(
    readStorage(STORAGE_BG_NOTICE_PENDING) === 'true' &&
      readStorage(STORAGE_BG_NOTICE_SEEN) !== 'true',
  );

  // Skydive Pure Orb 4-item Tray Popover preferences (no auto-mic, backend-acked)
  readonly dockPosition = signal<DockPosition>(normalizeDockPosition(readStorage(STORAGE_DOCK_POSITION)));
  readonly cursorSpeed = signal<CursorSpeed>(normalizeCursorSpeed(readStorage(STORAGE_CURSOR_SPEED)));
  readonly localVadEnabled = signal<boolean>(false);
  readonly localVadPending = signal<boolean>(false);
  readonly backgroundNoFocus = computed<boolean>(() => this.executionMode() !== 'DRIVE');
  readonly executionModePending = signal<boolean>(false);
  readonly trayError = signal<string>('');
  readonly coordinatorProjection = signal<CoordinatorProjection | null>(null);
  private localVadSeq = 0;
  private projectionResyncInFlight = false;

  desktopTokenValue(): string {
    return this.desktopToken;
  }

  setDockPosition(pos: DockPosition): void {
    const norm = normalizeDockPosition(pos);
    this.dockPosition.set(norm);
    writeStorage(STORAGE_DOCK_POSITION, norm);
    this.persistSkydivePreferences();
    if (this.isDesktopShell()) {
      void fetch(`/_desktop/window?mode=dock-snap&pos=${norm}`, {
        method: 'POST',
        headers: { 'X-Jarvis-Desktop-Token': this.desktopToken },
      }).catch(() => {});
    }
  }

  setCursorSpeed(speed: CursorSpeed): void {
    const norm = normalizeCursorSpeed(speed);
    this.cursorSpeed.set(norm);
    writeStorage(STORAGE_CURSOR_SPEED, norm);
    this.persistSkydivePreferences();
  }

  setLocalVadEnabled(enabled: boolean): void {
    const device = this.selectedDevice();
    const deviceId = this.selectedDeviceId() || null;
    if (enabled && (!deviceId || !this.feed.connected() || device?.status !== 'ONLINE')) {
      this.trayError.set('Chưa có Agent trực tuyến để bật nghe nền.');
      return;
    }
    if (!deviceId) {
      this.trayError.set('Chưa chọn thiết bị Windows Agent.');
      return;
    }
    const seq = ++this.localVadSeq;
    const prev = this.localVadEnabled();
    this.localVadPending.set(true);
    this.trayError.set('');
    fetch('/api/v1/voice/devices/' + encodeURIComponent(deviceId))
      .then((r) => (r.ok ? r.json() : null))
      .then((cur: { background?: boolean } | null) => {
        const bg = Boolean(cur?.background);
        this.auth
          .mutate<{ enabled: boolean; background: boolean }>(
            'PUT',
            '/api/v1/voice/devices/' + encodeURIComponent(deviceId),
            { enabled, background: bg },
          )
          .pipe(catchError(() => of(null)))
          .subscribe((res) => {
            if (seq !== this.localVadSeq || deviceId !== (this.selectedDeviceId() || null)) return;
            this.localVadPending.set(false);
            if (!res) {
              this.localVadEnabled.set(prev);
              this.trayError.set('Không cập nhật được nghe nền cục bộ.');
              return;
            }
            const confirmed = Boolean(res.enabled);
            this.localVadEnabled.set(confirmed);
            this.alwaysListeningOptIn.set(confirmed);
            writeStorage(STORAGE_LOCAL_VAD, String(confirmed));
            this.persistSkydivePreferences();
          });
      })
      .catch(() => {
        if (seq !== this.localVadSeq || deviceId !== (this.selectedDeviceId() || null)) return;
        this.localVadPending.set(false);
        this.localVadEnabled.set(prev);
        this.trayError.set('Không cập nhật được nghe nền cục bộ.');
      });
  }

  setBackgroundNoFocus(enabled: boolean): void {
    const targetMode: DesktopExecutionMode = enabled ? 'BACKGROUND' : 'DRIVE';
    const prevMode = this.executionMode();
    const revision = ++this.executionModeRevision;
    this.executionModePending.set(true);
    this.trayError.set('');
    this.chat
      .setExecutionMode(targetMode)
      .pipe(catchError(() => of(null)))
      .subscribe((res) => {
        if (this.executionModeRevision !== revision) return;
        this.executionModePending.set(false);
        if (!res) {
          this.executionMode.set(prevMode);
          this.trayError.set('Không thể đổi chế độ điều khiển (máy chủ từ chối hoặc ngoại tuyến).');
          return;
        }
        const confirmed = normalizeExecutionMode(res.mode);
        this.executionMode.set(confirmed);
        writeStorage(STORAGE_EXECUTION_MODE, confirmed);
        writeStorage(STORAGE_BG_NO_FOCUS, String(confirmed !== 'DRIVE'));
        this.broadcast?.postMessage({ type: 'executionMode', value: confirmed });
        this.persistSkydivePreferences();
      });
  }

  refreshProjection(conversationId?: string | null): void {
    const convId = conversationId ?? this.activeConversationId();
    this.chat
      .projection(convId)
      .pipe(catchError(() => of(null)))
      .subscribe((incoming) => {
        if (!incoming) return;
        let shouldResync = false;
        this.coordinatorProjection.update((current) => {
          const reduced = applyProjection(current, incoming);
          shouldResync = reduced.needsSnapshotResync;
          return reduced.projection;
        });
        if (shouldResync && !this.projectionResyncInFlight) {
          this.projectionResyncInFlight = true;
          this.chat
            .projection(convId)
            .pipe(catchError(() => of(null)))
            .subscribe((snapshot) => {
              this.projectionResyncInFlight = false;
              if (snapshot && this.activeConversationId() === convId) {
                this.coordinatorProjection.update((current) => {
                  if (current?.runId !== incoming.runId || snapshot.runId !== incoming.runId) return current;
                  return applyProjection(current, snapshot).projection;
                });
              }
            });
        }
      });
  }

  applyRemoteSkydivePreferences(raw: unknown): void {
    if (!raw || typeof raw !== 'object') return;
    const p = raw as Record<string, unknown>;
    if (p['geometrySnapshot'] !== false && typeof p['dockPosition'] === 'string') {
      const pos = normalizeDockPosition(p['dockPosition']);
      this.dockPosition.set(pos);
      writeStorage(STORAGE_DOCK_POSITION, pos);
    }
    if (typeof p['cursorSpeed'] === 'string') {
      const sp = normalizeCursorSpeed(p['cursorSpeed']);
      this.cursorSpeed.set(sp);
      writeStorage(STORAGE_CURSOR_SPEED, sp);
    }
    // Never auto-enable mic or elevate execution mode to DRIVE from cached/remote UI preferences.
  }

  private persistSkydivePreferences(): void {
    if (!this.isDesktopShell()) return;
    void fetch('/_desktop/preferences', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Jarvis-Desktop-Token': this.desktopToken,
      },
      body: JSON.stringify({
        theme: this.themeVariant(),
        motion: this.motionPreference(),
        ambientPosition: this.ambientPosition(),
        dockPosition: this.dockPosition(),
        cursorSpeed: this.cursorSpeed(),
        localVadEnabled: this.localVadEnabled(),
        backgroundNoFocus: this.backgroundNoFocus(),
        alwaysListeningOptIn: this.localVadEnabled(),
        backgroundOperation: this.keepRunningOnClose(),
        keepRunning: this.keepRunningOnClose(),
      }),
    }).catch(() => {});
  }

  hideTrayPopover(): void {
    if (!this.isDesktopShell()) return;
    void fetch('/_desktop/window?mode=tray-popover-hide', {
      method: 'POST',
      headers: { 'X-Jarvis-Desktop-Token': this.desktopToken },
    }).catch(() => {});
  }

  resizeDockWindow(width: number, height: number, pos: DockPosition): void {
    if (!this.isDesktopShell()) return;
    void fetch(`/_desktop/window?mode=ambient-resize&w=${Math.round(width)}&h=${Math.round(height)}&pos=${pos}`, {
      method: 'POST',
      headers: { 'X-Jarvis-Desktop-Token': this.desktopToken },
    }).catch(() => {});
  }

  triggerDesktopEmergencyStop(): void {
    if (!this.isDesktopShell()) return;
    void fetch('/_desktop/window?mode=emergency-stop', {
      method: 'POST',
      headers: { 'X-Jarvis-Desktop-Token': this.desktopToken },
    }).catch(() => {});
  }

  private mainWasVisible = true;
  private desktopExiting = false;
  private suppressNextHideAutoOpen = false;
  private openingAmbientFromHide = false;
  private desktopPrefsSyncedOnce = false;

  setKeepRunningOnClose(enabled: boolean): void {
    this.keepRunningOnClose.set(enabled);
    writeStorage(STORAGE_KEEP_RUNNING, String(enabled));
    this.broadcast?.postMessage({ type: 'keepRunningOnClose', value: enabled });
    this.persistDesktopPreferences();
  }

  markBackgroundNoticeSeen(): void {
    this.backgroundNoticePending.set(false);
    writeStorage(STORAGE_BG_NOTICE_SEEN, 'true');
    removeStorage(STORAGE_BG_NOTICE_PENDING);
    this.broadcast?.postMessage({ type: 'backgroundNoticeSeen', value: true });
  }

  triggerBackgroundNoticeIfFirstTime(): void {
    if (readStorage(STORAGE_BG_NOTICE_SEEN) === 'true') return;
    writeStorage(STORAGE_BG_NOTICE_PENDING, 'true');
    this.backgroundNoticePending.set(true);
    this.broadcast?.postMessage({ type: 'backgroundNoticePending', value: true });
  }

  exitDesktop(): void {
    this.desktopExiting = true;
    void fetch('/_desktop/window?mode=exit', {
      method: 'POST',
      headers: { 'X-Jarvis-Desktop-Token': this.desktopToken },
    }).catch(() => {});
  }
  readonly alwaysListeningOptIn = signal(readStorage(STORAGE_ALWAYS_LISTEN) === 'true');
  readonly systemLightMode = signal(
    typeof window !== 'undefined' && typeof window.matchMedia === 'function'
      ? window.matchMedia('(prefers-color-scheme: light)').matches
      : false,
  );
  readonly resolvedColorMode = computed<'dark' | 'light'>(() => {
    const pref = this.colorModePreference();
    if (pref === 'light' || pref === 'dark') return pref;
    return this.systemLightMode() ? 'light' : 'dark';
  });
  readonly systemReducedMotion = signal(
    typeof window !== 'undefined' && typeof window.matchMedia === 'function'
      ? window.matchMedia('(prefers-reduced-motion: reduce)').matches
      : false,
  );

  readonly reducedMotion = computed(() => {
    const pref = this.motionPreference();
    if (pref === 'reduced') return true;
    if (pref === 'high') return false;
    return this.systemReducedMotion();
  });

  // Backwards-compatible helper aliases retained cleanly
  readonly sphereQuality = this.motionPreference;
  readonly effectiveSphereMode = computed<'high' | 'reduced'>(() =>
    this.reducedMotion() ? 'reduced' : 'high',
  );

  private readonly initialized = signal(false);
  private readonly broadcast =
    typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel('nexa-sentient-sync') : null;
  private modelInitializedFromCatalog = false;

  readonly devices = computed(() =>
    this.feed.devices().filter((device) => device.status !== 'REVOKED'),
  );

  readonly selectedDeviceId = computed(() => {
    const list = this.devices();
    const chosen = this.chosenDeviceId();
    return (
      list.find((d) => d.id === chosen) ??
      list.find((d) => d.status === 'ONLINE') ??
      list[0]
    )?.id ?? '';
  });

  readonly selectedDevice = computed(() =>
    this.devices().find((d) => d.id === this.selectedDeviceId()),
  );

  readonly deviceOnline = computed(
    () => this.feed.connected() && this.selectedDevice()?.status === 'ONLINE',
  );

  readonly cloudConfigured = computed(() =>
    this.providers().some((p) => p.id === 'deepseek' && p.available),
  );
  readonly deepseekConfigured = computed(() =>
    this.providers().some((p) => p.id === 'deepseek' && p.available),
  );
  readonly aiSummary = computed(() => {
    const list = this.providers().filter((p) => p.id === 'deepseek');
    const available = list.some((p) => p.available);
    const failedCheck = list.find((p) => p.lastCheck?.errorCode)?.lastCheck ?? null;
    const healthyCheck = list.find((p) => p.lastCheck && !p.lastCheck.errorCode)?.lastCheck ?? null;
    const reason = list.find((p) => !p.available && p.reason)?.reason ?? null;
    return {
      configured: available,
      healthyCheck,
      failedCheck,
      reason,
      models: list,
    };
  });

  readonly latestSpeechJob = computed(() => this.speechJobs()[0] ?? null);
  readonly activeSpeechJob = computed(() => {
    const job = this.latestSpeechJob();
    if (!job) return null;
    return ['QUEUED', 'SYNTHESIZING', 'SENDING', 'RECEIVING', 'SPEAKING'].includes(job.status)
      ? job
      : null;
  });

  readonly activeRunningTool = computed<ToolRequest | null>(
    () => this.feed.toolHistory().find((t) => t.status === 'RUNNING' || t.status === 'QUEUED') ?? null,
  );

  readonly approvalSurface=signal<'workspace'|'ambient'>('workspace');
  readonly pendingApprovalRaw = computed<ToolRequest | null>(
    () => this.feed.toolHistory().find((t) => t.status === 'PENDING_APPROVAL') ?? null,
  );

  readonly pendingApproval = computed(()=> {
    const raw=this.pendingApprovalRaw();
    if(!this.orbHost && this.isDesktopShell() && (location.pathname==='/ambient') !== (this.approvalSurface()==='ambient'))return null;
    return raw;
  });
  setApprovalSurface(value:'workspace'|'ambient'){this.approvalSurface.set(value);this.broadcast?.postMessage({type:'approvalSurface',value});}
  readonly pendingApprovalsCount = computed(
    () => this.feed.toolHistory().filter((t) => t.status === 'PENDING_APPROVAL').length,
  );

  readonly latestTurn = computed<Turn | null>(() => this.turns().at(-1) ?? null);

  readonly latestTurnIsPartial = computed(() => {
    const turn = this.latestTurn();
    if (!turn) return false;
    const task = this.latestTask();
    if (task && task.id === turn.id) {
      if (
        task.state === 'PARTIALLY_SUCCEEDED' ||
        task.state === 'NOT_VERIFIED' ||
        task.steps.some((s) =>
          ['PLAYBACK_NOT_VERIFIED', 'PLAYBACK_BLOCKED', 'TARGET_CLOSED', 'PLAYBACK_TIMEOUT'].includes(
            s.errorCode ?? '',
          ),
        )
      ) {
        return true;
      }
    }
    const text = `${turn.reply ?? ''} ${turn.toolResult ?? ''} ${turn.errorCode ?? ''}`;
    return /Chưa xác minh được video đang phát|Chưa xác minh được video đã phát|PLAYBACK_NOT_VERIFIED|PLAYBACK_BLOCKED|PARTIAL/i.test(
      text,
    );
  });

  readonly aiState = computed<AmbientVisualState>(() => {
    if (this.pendingApproval()) return 'waiting_approval';
    if (this.activeSpeechJob()?.status === 'SPEAKING') return 'speaking';
    if (this.activeRunningTool()) return 'executing';
    if (this.listeningActive()) return 'listening';
    if (this.chatThinking()) return 'thinking';
    if (!this.feed.connected()) return 'offline';
    const dev = this.selectedDevice();
    if (dev && dev.status !== 'ONLINE') return 'offline';
    if (this.latestSpeechJob()?.status === 'FAILED' || this.lastChatError()) return 'error';
    const last = this.latestTurn();
    if (last && this.dismissalOutcomeTurnId() !== last.id) {
      if (this.latestTurnIsPartial()) return 'partial';
      if (last.status === 'SUCCEEDED' && last.tool?.status === 'SUCCEEDED') return 'completion';
    }
    return 'idle';
  });

  readonly ambientState = computed<AmbientVisualState>(() => {
    if (this.pendingApproval()) return 'waiting_approval';
    if (this.activeSpeechJob()?.status === 'SPEAKING') return 'speaking';
    if (this.activeRunningTool()) return 'executing';
    if (this.listeningActive()) return 'listening';
    if (this.chatThinking()) return 'thinking';
    if (this.lastChatError() || this.latestSpeechJob()?.status === 'FAILED') {
      return 'error';
    }
    if (!this.feed.connected()) {
      return 'offline';
    }
    const dev = this.selectedDevice();
    if (dev && dev.status !== 'ONLINE') {
      return 'offline';
    }
    const last = this.latestTurn();
    if (last && this.dismissalOutcomeTurnId() !== last.id) {
      if (this.latestTurnIsPartial()) return 'partial';
      if (last.status === 'SUCCEEDED' && (last.tool?.status === 'SUCCEEDED' || last.reply)) {
        return 'completion';
      }
    }
    return 'idle';
  });

  readonly aiStateInfo = computed(() => {
    const s = this.ambientState();
    switch (s) {
      case 'listening':
        return { state: s, label: 'Đang nghe...', detail: 'Đang thu âm câu lệnh của bạn.' };
      case 'thinking':
        return { state: s, label: 'Đang suy nghĩ...', detail: 'Đang phân tích ngữ cảnh.' };
      case 'executing':
        return {
          state: s,
          label: describeRunningAction(this.activeRunningTool()),
          detail: 'Đang xử lý yêu cầu trên Windows.',
        };
      case 'speaking':
        return { state: s, label: 'Đang trả lời...', detail: 'Đang phát giọng nói qua Windows Agent.' };
      case 'waiting_approval':
        return { state: s, label: 'Yêu cầu xác nhận tác vụ', detail: 'Đang chờ Owner cho phép hoặc từ chối.' };
      case 'completion':
        return { state: s, label: 'Đã hoàn tất', detail: 'Tác vụ đã được xác minh.' };
      case 'partial':
        return { state: s, label: 'Hoàn tất một phần', detail: 'Một phần yêu cầu chưa được xác minh. Xem chi tiết tác vụ.' };
      case 'offline':
        return {
          state: s,
          label: !this.feed.connected() ? 'Chưa kết nối máy chủ' : 'Windows Agent ngoại tuyến',
          detail: !this.feed.connected()
            ? 'Đang chờ đồng bộ lại với máy chủ NEXA.'
            : 'Thiết bị Windows Agent hiện chưa sẵn sàng.',
        };
      case 'error':
        return {
          state: s,
          label: 'Không thể hoàn tất yêu cầu',
          detail: this.lastChatErrorMessage() || 'Yêu cầu chưa hoàn tất.',
        };
      default:
        return { state: 'idle' as const, label: 'Sẵn sàng', detail: 'Sẵn sàng hỗ trợ bạn.' };
    }
  });

  constructor() {
    const visible = (event: Event) => {
      const nextVisible = Boolean((event as CustomEvent<boolean>).detail);
      const prevVisible = this.mainWasVisible;
      this.nativeVisible.set(nextVisible);
      this.mainWasVisible = nextVisible;
      if (this.orbHost) {
        if (!nextVisible) this.orbPanelOpen.set(false);
        return;
      }
      const isAmbientRoute = typeof location !== 'undefined' && location.pathname === '/ambient';
      if (nextVisible) {
        this.suppressNextHideAutoOpen = false;
        this.openingAmbientFromHide = false;
        if (!isAmbientRoute) {
          this.setApprovalSurface('workspace');
        }
        return;
      }
      if (!isAmbientRoute) {
        void this.handleMainWindowHidden(prevVisible);
      }
    };
    const tray = (event: Event) => {
      if (!this.trayHost) return;
      const detail = (event as CustomEvent).detail;
      if (!Number.isSafeInteger(detail?.rev) || detail.rev < (this.trayState()?.rev ?? 0)) return;
      this.nativeVisible.set(!!detail.visible);
      this.trayPinned.set(!!detail.pinned);
      this.trayState.set({mode: detail.mode, rev: detail.rev});
    };
    window.addEventListener('nexa-tray-state', tray);
    const onExit = () => {
      this.desktopExiting = true;
    };
    window.addEventListener('nexa-window-visibility', visible);
    window.addEventListener('nexa-exit', onExit);
    inject(DestroyRef).onDestroy(() => {
      window.removeEventListener('nexa-window-visibility', visible);
      window.removeEventListener('nexa-exit', onExit);
      window.removeEventListener('nexa-tray-state', tray);
    });
    const consent=inject(CloudConsentService);
    effect(()=>{if(this.owner())consent.refresh();else consent.values.set([]);});
    effect(() => {
      const theme = this.themeVariant();
      const colorMode = this.resolvedColorMode();
      const reduced = this.reducedMotion();
      const root = this.doc?.documentElement;
      if (root) {
        root.dataset['theme'] = theme;
        root.dataset['colorMode'] = colorMode;
        root.dataset['reducedMotion'] = reduced ? 'true' : 'false';
      }
    });

    if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
      const mql = window.matchMedia('(prefers-reduced-motion: reduce)');
      const onChange = (e: MediaQueryListEvent) => this.systemReducedMotion.set(e.matches);
      mql.addEventListener('change', onChange);

      const lightMql = window.matchMedia('(prefers-color-scheme: light)');
      const onLightChange = (e: MediaQueryListEvent) => this.systemLightMode.set(e.matches);
      lightMql.addEventListener('change', onLightChange);
    }

    if (this.broadcast) {
      this.broadcast.onmessage = (event: MessageEvent<{ type: string; value: unknown }>) => {
        const msg = event.data;
        if (!msg) return;
        if (msg.type === 'conversation') {
          this.activeConversationId.set((msg.value as string) || null);
        } else if (msg.type === 'model' && msg.value) {
          if (msg.value === 'deepseek-flash') this.selectedModel.set(msg.value);
        } else if (msg.type === 'executionMode' && msg.value) {
          this.executionModeRevision++;
          const mode = normalizeExecutionMode(String(msg.value));
          this.executionMode.set(mode);
          writeStorage(STORAGE_EXECUTION_MODE, mode);
        } else if (msg.type === 'theme' && msg.value) {
          this.themeVariant.set(normalizeTheme(String(msg.value)));
        } else if (msg.type === 'colorMode' && msg.value) {
          this.colorModePreference.set(normalizeColorMode(String(msg.value)));
        } else if (msg.type === 'motion' && msg.value) {
          this.motionPreference.set(normalizeMotion(String(msg.value)));
        } else if(msg.type==='approvalSurface'&&(msg.value==='ambient'||msg.value==='workspace')){this.approvalSurface.set(msg.value);
        } else if (msg.type === 'ambientPosition' && msg.value) {
          this.ambientPosition.set(normalizeAmbientPosition(String(msg.value)));
        } else if (msg.type === 'keepRunningOnClose' && typeof msg.value === 'boolean') {
          this.keepRunningOnClose.set(msg.value);
        } else if (msg.type === 'backgroundNoticePending' && msg.value === true) {
          if (readStorage(STORAGE_BG_NOTICE_SEEN) !== 'true') {
            this.backgroundNoticePending.set(true);
          }
        } else if (msg.type === 'backgroundNoticeSeen' && msg.value === true) {
          this.backgroundNoticePending.set(false);
        } else if (msg.type === 'nexaNavigation' && this.isDesktopShell()
            && location.pathname !== '/ambient') {
          if (msg.value === 'open_memory') void this.router.navigateByUrl('/settings/bo-nho');
          if (msg.value === 'open_history') {
            void this.router.navigateByUrl('/').then(() => this.toggleHistoryDrawer(true));
          }
        } else if (msg.type === 'dismissOutcome') {
          this.dismissalOutcomeTurnId.set((msg.value as string) || null);
        }
      };
    }

    if (typeof window !== 'undefined') {
      window.addEventListener('storage', (event) => {
        if (event.key === STORAGE_THEME) this.themeVariant.set(normalizeTheme(event.newValue));
        if (event.key === STORAGE_COLOR_MODE) {
          this.colorModePreference.set(normalizeColorMode(event.newValue));
        }
        if (event.key === STORAGE_MOTION) this.motionPreference.set(normalizeMotion(event.newValue));
        if (event.key === STORAGE_AMBIENT_POS) {
          this.ambientPosition.set(normalizeAmbientPosition(event.newValue));
        }
        if (event.key === STORAGE_KEEP_RUNNING) {
          this.keepRunningOnClose.set(
            parseStoredBoolean(event.newValue, DEFAULT_KEEP_RUNNING_ON_CLOSE),
          );
        }
        if (event.key === STORAGE_BG_NOTICE_SEEN && event.newValue === 'true') {
          this.backgroundNoticePending.set(false);
        }
        if (
          event.key === STORAGE_BG_NOTICE_PENDING &&
          event.newValue === 'true' &&
          readStorage(STORAGE_BG_NOTICE_SEEN) !== 'true'
        ) {
          this.backgroundNoticePending.set(true);
        }
        if (event.key === STORAGE_CONV) this.activeConversationId.set(event.newValue);
        if (event.key === STORAGE_MODEL && event.newValue) {
          if (event.newValue === 'deepseek-flash') this.selectedModel.set(event.newValue);
        }
        if (event.key === STORAGE_EXECUTION_MODE) {
          this.executionModeRevision++;
          this.executionMode.set(normalizeExecutionMode(event.newValue));
        }
      });
    }

    // Provider catalog sync
    effect((onCleanup) => {
      if (!this.initialized()) return;
      this.feed.chatChange();
      const sub = this.chat
        .providers()
        .pipe(catchError(() => of(null)))
        .subscribe((res) => {
          if (!res) return;
          this.providers.set(res.providers.filter(p => p.id === 'deepseek' && p.model === 'deepseek-flash'));
          this.defaultModel.set('deepseek-flash');
          if (!this.modelInitializedFromCatalog) {
            const saved = readStorage(STORAGE_MODEL);
            const chosen =
              saved === 'deepseek-flash' && this.providers().some((p) => p.model === saved)
                ? (saved as ChatModel)
                : ('deepseek-flash' as ChatModel);
            this.selectedModel.set(chosen);
            this.modelInitializedFromCatalog = true;
          }
        });
      onCleanup(() => sub.unsubscribe());
    });

    // Shared conversation list
    effect((onCleanup) => {
      if (!this.initialized()) return;
      this.feed.chatChange();
      const sub = this.chat
        .conversations()
        .pipe(catchError(() => of([])))
        .subscribe((items) => {
          this.conversations.set(items);
          const current = this.activeConversationId();
          if (!current || !items.some((i) => i.id === current)) {
            this.setActiveConversation(items[0]?.id ?? null, false);
          }
        });
      onCleanup(() => sub.unsubscribe());
    });

    // Shared turns + latest task summary across Workspace & Ambient
    effect((onCleanup) => {
      if (!this.initialized()) return;
      this.feed.chatChange();
      const convId = this.activeConversationId();
      if (!convId) {
        this.turns.set([]);
        this.latestTask.set(null);
        this.chatThinking.set(false);
        return;
      }
      const sub = this.chat
        .messages(convId)
        .pipe(catchError(() => of(null)))
        .subscribe((list) => {
          if (!list || this.activeConversationId() !== convId) return;
          this.turns.set(list);
          this.chatThinking.set(list.some((t) => t.status === 'QUEUED' || t.status === 'RUNNING'));
          const latest = list.at(-1) ?? null;
          this.consumeNexaUi(convId, latest);
          const playbackWarning = isNativePlaybackWarning(latest?.errorCode);
          this.lastChatError.set(Boolean(latest?.status === 'FAILED' && latest.errorCode && !playbackWarning));
          const specificSemantic =
            latest?.status === 'FAILED' && !playbackWarning &&
            latest.errorCode === 'SEMANTIC_PROPOSAL_INVALID' &&
            latest.reply &&
            latest.reply !== `AI chưa hoàn tất yêu cầu (${latest.errorCode}).`;
          this.lastChatErrorMessage.set(
            latest?.status === 'FAILED' && !playbackWarning
              ? specificSemantic
                ? latest.reply!
                : turnError(latest.errorCode)
              : '',
          );
          if (this.latestTask()?.id !== latest?.id) {
            this.latestTask.set(null);
          }
          if (latest && (latest.tool || latest.toolResult || latest.status === 'WAITING_TOOL'
              || (latest.status === 'FAILED' && hasRecoveryCode(latest.errorCode))
              || (this.latestTask()?.id === latest.id && latest.status === 'QUEUED'))) {
            this.chat
              .task(latest.id)
              .pipe(catchError(() => of(null)))
              .subscribe((tView) => {
                if (tView && tView.id === latest.id && tView.conversationId === convId &&
                    this.activeConversationId() === convId && this.latestTurn() === latest) {
                  this.latestTask.set(tView);
                }
              });
          } else {
            this.latestTask.set(null);
          }
        });
      onCleanup(() => sub.unsubscribe());
    });

    // Device speech settings
    effect((onCleanup) => {
      if (!this.initialized()) return;
      const deviceId = this.selectedDeviceId();
      if (!deviceId) {
        this.voiceSettings.set(null);
        return;
      }
      const sub = this.speech
        .settings(deviceId)
        .pipe(catchError(() => of(null)))
        .subscribe((s) => {
          if (s) this.voiceSettings.set(s);
        });
      onCleanup(() => sub.unsubscribe());
    });

    // Device speech jobs
    effect((onCleanup) => {
      if (!this.initialized()) return;
      const deviceId = this.selectedDeviceId();
      this.feed.speechChange();
      if (!deviceId) {
        this.speechJobs.set([]);
        return;
      }
      const sub = this.speech
        .jobs(deviceId)
        .pipe(catchError(() => of([])))
        .subscribe((jobs) => {
          this.speechJobs.set(jobs);
        });
      onCleanup(() => sub.unsubscribe());
    });
  }

  initSession(destroyRef: DestroyRef): void {
    this.setApprovalSurface('workspace');
    // Old local storage must not implicitly restore DRIVE before the authenticated preference loads.
    this.executionModeRevision++;
    this.executionMode.set('BACKGROUND');
    this.initialized.set(true);
    void this.loadBuildMeta();
    this.auth
      .me()
      .pipe(takeUntilDestroyed(destroyRef), catchError(() => of(null)))
      .subscribe((owner) => {
        if (owner) {
          this.owner.set(owner);
          const revision = this.executionModeRevision;
          this.chat.getExecutionMode()
            .pipe(takeUntilDestroyed(destroyRef), catchError(() => of(null)))
            .subscribe((state) => {
              if (!state || !this.initialized() || this.owner()?.id !== owner.id || this.executionModeRevision !== revision) return;
              const mode = normalizeExecutionMode(state.mode);
              this.executionMode.set(mode);
              writeStorage(STORAGE_EXECUTION_MODE, mode);
            });
        }
      });
    this.speech
      .catalog()
      .pipe(takeUntilDestroyed(destroyRef), catchError(() => of(null)))
      .subscribe((cat) => {
        if (cat) {
          this.speechConfigured.set(cat.configured);
          this.speechVoices.set(cat.voices);
        }
      });
  }

  async loadBuildMeta(): Promise<void> {
    if (typeof fetch !== 'function') return;
    try {
      const res = await fetch('/_desktop/version', { cache: 'no-store' });
      const contentType = res.headers.get('content-type') ?? '';
      if (res.ok && contentType.includes('application/json')) {
        const isDesktop = (this.orbHost || this.overlayHost || this.trayHost) && res.headers.get('x-jarvis-desktop-shell') === '1';
        if (isDesktop) {
          this.desktopToken = res.headers.get('x-jarvis-desktop-token') ?? '';
        }
        this.isDesktopShell.set(isDesktop);
        this.supportsAmbientDrag.set(
          isDesktop && res.headers.get('x-jarvis-ambient-drag') === '1',
        );
        const meta = (await res.json()) as BuildMeta;
        this.buildMeta.set(meta);
        if (isDesktop && !this.overlayHost) {
          void this.loadDesktopPreferences();
        }
        return;
      }
    } catch {
      // Browser mode fallback below
    }
    try {
      const res = await fetch('/build-meta.json', { cache: 'no-store' });
      if (res.ok && (res.headers.get('content-type') ?? '').includes('application/json')) {
        this.buildMeta.set((await res.json()) as BuildMeta);
      }
    } catch {
      // Optional during ng serve
    }
  }

  private async handleMainWindowHidden(prevVisible: boolean): Promise<void> {
    const isAmbientRoute = typeof location !== 'undefined' && location.pathname === '/ambient';
    const precheck = shouldOpenAmbientOnHide(
      this.keepRunningOnClose(),
      this.isDesktopShell(),
      false,
      this.desktopExiting,
      {
        isAmbientRoute,
        alreadyHidden: !prevVisible,
        suppressed: this.suppressNextHideAutoOpen,
        openingInFlight: this.openingAmbientFromHide,
      },
    );
    if (!precheck) {
      this.suppressNextHideAutoOpen = false;
      return;
    }

    this.openingAmbientFromHide = true;
    try {
      this.triggerBackgroundNoticeIfFirstTime();
      let ambientVisible = false;
      try {
        const res = await fetch('/_desktop/version', { cache: 'no-store' });
        ambientVisible = res.headers.get('x-jarvis-ambient-visible') === '1';
      } catch {
        // Ignore version probe errors cleanly.
      }
      const allowed = shouldOpenAmbientOnHide(
        this.keepRunningOnClose(),
        this.isDesktopShell(),
        ambientVisible,
        this.desktopExiting,
        {
          isAmbientRoute,
          alreadyHidden: false,
          suppressed: this.suppressNextHideAutoOpen,
          openingInFlight: false,
        },
      );
      if (!allowed) {
        return;
      }
      this.setApprovalSurface('ambient');
      const headers = this.desktopToken
        ? { 'X-Jarvis-Desktop-Token': this.desktopToken }
        : undefined;
      await fetch(
        '/_desktop/window?mode=ambient&pos=' + encodeURIComponent(this.effectiveAmbientPosition()),
        { method: 'POST', headers },
      ).catch(() => {});
    } catch {
      this.openingAmbientFromHide = false;
    }
  }

  private async loadDesktopPreferences(): Promise<void> {
    let remote: RemoteDesktopPreferenceSnapshot | null = null;
    try {
      const headers = this.desktopToken ? { 'X-Jarvis-Desktop-Token': this.desktopToken } : undefined;
      const res = await fetch('/_desktop/preferences', { cache: 'no-store', headers });
      if (res.ok) {
        remote = (await res.json()) as RemoteDesktopPreferenceSnapshot;
      }
    } catch {
      // Ignore if preferences not stored yet
    }

    if (remote?.theme) this.applyTheme(normalizeTheme(remote.theme), false);
    if (remote?.motion) this.applyMotion(normalizeMotion(remote.motion), false);
    if (typeof remote?.alwaysListeningOptIn === 'boolean') {
      this.alwaysListeningOptIn.set(remote.alwaysListeningOptIn);
      writeStorage(STORAGE_ALWAYS_LISTEN, String(remote.alwaysListeningOptIn));
    }

    const merged = mergeDesktopPreferences(
      {
        keepRunningRaw: readStorage(STORAGE_KEEP_RUNNING),
        ambientPositionRaw: readStorage(STORAGE_AMBIENT_POS),
        ambientPositionVersionRaw: readStorage(STORAGE_AMBIENT_POS_VERSION),
      },
      remote,
      this.supportsAmbientDrag(),
    );
    this.keepRunningOnClose.set(merged.keepRunningOnClose);
    this.ambientPosition.set(merged.ambientPosition);
    if (this.supportsAmbientDrag()) {
      this.applyAmbientPosition(merged.ambientPosition, false);
    }

    if (!this.desktopPrefsSyncedOnce && this.desktopToken) {
      this.desktopPrefsSyncedOnce = true;
      if (merged.shouldSyncToExe) {
        this.persistDesktopPreferences();
      }
    }
  }

  private persistDesktopPreferences(): void {
    if (!this.isDesktopShell() || typeof fetch !== 'function') return;
    const body = buildDesktopPreferencesPayload({
      theme: this.themeVariant(),
      motion: this.motionPreference(),
      ambientPosition: this.effectiveAmbientPosition(),
      alwaysListeningOptIn: this.alwaysListeningOptIn(),
      keepRunningOnClose: this.keepRunningOnClose(),
    });
    const headers: Record<string, string> = { 'Content-Type': 'application/json' };
    if (this.desktopToken) headers['X-Jarvis-Desktop-Token'] = this.desktopToken;
    void fetch('/_desktop/preferences', {
      method: 'POST',
      headers,
      body: JSON.stringify(body),
    }).catch(() => {});
  }

  setActiveConversation(id: string | null, broadcast = true): void {
    if (this.activeConversationId() !== id) {
      this.turns.set([]);
      this.latestTask.set(null);
      this.lastChatError.set(false);
      this.lastChatErrorMessage.set('');
      this.chatThinking.set(false);
    }
    this.activeConversationId.set(id);
    if (id) {
      writeStorage(STORAGE_CONV, id);
    } else {
      try {
        localStorage.removeItem(STORAGE_CONV);
      } catch {}
    }
    if (broadcast) this.broadcast?.postMessage({ type: 'conversation', value: id });
  }

  setSelectedModel(model: ChatModel, broadcast = true): void {
    this.selectedModel.set(model);
    this.modelInitializedFromCatalog = true;
    writeStorage(STORAGE_MODEL, model);
    if (broadcast) this.broadcast?.postMessage({ type: 'model', value: model });
  }

  setExecutionMode(mode: DesktopExecutionMode, broadcast = true): void {
    this.executionModeRevision++;
    const normalized = normalizeExecutionMode(mode);
    this.executionMode.set(normalized);
    writeStorage(STORAGE_EXECUTION_MODE, normalized);
    if (broadcast) this.broadcast?.postMessage({ type: 'executionMode', value: normalized });
    if (this.initialized()) {
      this.chat
        .setExecutionMode(normalized)
        .pipe(catchError(() => of(null)))
        .subscribe();
    }
  }

  applyDefaultModelFromSettings(model: ChatModel): void {
    this.defaultModel.set(model);
    this.setSelectedModel(model);
  }

  dismissAmbientOutcome(turnId: string | null): void {
    this.dismissalOutcomeTurnId.set(turnId);
    this.broadcast?.postMessage({ type: 'dismissOutcome', value: turnId });
  }

  private consumeNexaUi(conversation: string, turn: Turn | null): void {
    if (!turn || turn.status !== 'SUCCEEDED' || !turn.nexaAction || this.lastNexaUiRequest === turn.id) return;
    const labels: Readonly<Record<string, string>> = {
      'confirm:open_settings': 'Mở cài đặt NEXA', 'confirm:open_memory': 'Mở bộ nhớ cá nhân',
      'confirm:open_history': 'Mở lịch sử hội thoại', 'confirm:ambient': 'Chuyển sang Ambient',
      'confirm:workspace': 'Mở Workspace', 'confirm:copy_reply': 'Chép câu trả lời trước vào clipboard',
      'confirm:cancel_task': 'Hủy tác vụ trong cuộc trò chuyện này',
      'confirm:stop_speech': 'Dừng đọc trên thiết bị đã chọn', 'confirm:replay_reply': 'Phát lại câu trả lời trước',
    };
    const label = labels[turn.nexaAction];
    if (!label) return;
    if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return;
    if (!this.orbHost && this.isDesktopShell() && (location.pathname === '/ambient') !== (this.approvalSurface() === 'ambient')) return;
    const device = this.selectedDeviceId() || null;
    this.lastNexaUiRequest = turn.id;
    const allow = window.confirm(label + '?');
    this.chat.takeNexaAction(conversation, turn.id, device, allow).subscribe({
      next: (command) => {
        if (!command || this.activeConversationId() !== conversation || (this.selectedDeviceId() || null) !== device) return;
        switch (command.action) {
          case 'ambient': this.switchMode('ambient'); break;
          case 'workspace': this.switchMode('workspace'); break;
          case 'open_settings': this.switchMode('workspace', '/settings/chung'); break;
          case 'open_memory':
            if (this.isDesktopShell() && location.pathname === '/ambient') {
              this.switchMode('workspace');
              this.broadcast?.postMessage({ type: 'nexaNavigation', value: 'open_memory' });
            } else void this.router.navigateByUrl('/settings/bo-nho');
            break;
          case 'open_history':
            if (this.isDesktopShell() && location.pathname === '/ambient') {
              this.switchMode('workspace');
              this.broadcast?.postMessage({ type: 'nexaNavigation', value: 'open_history' });
            } else {
              this.switchMode('workspace', '/');
              this.toggleHistoryDrawer(true);
            }
            break;
          case 'copy_reply':
            if (command.text && navigator.clipboard) {
              void navigator.clipboard.writeText(command.text).catch(() => this.nexaClipboardError());
            } else this.nexaClipboardError();
            break;
        }
      },
      error: () => {
        this.lastChatErrorMessage.set('Không thể thực hiện lệnh trên giao diện NEXA.');
        this.lastChatError.set(true);
      },
    });
  }

  private nexaClipboardError(): void {
    this.lastChatErrorMessage.set('Không thể ghi clipboard trên giao diện này.');
    this.lastChatError.set(true);
  }

  showVoiceWindow(id:string):void {
    if (this.orbHost) {
      this.orbPanelOpen.set(false);
      window.dispatchEvent(new Event('nexa-show-orb'));
      if (!this.nativeVisible() && this.desktopToken) {
        void fetch('/_desktop/window?mode=voice&id=' + encodeURIComponent(id), {
          method: 'POST', headers: { 'X-Jarvis-Desktop-Token': this.desktopToken },
        }).catch(() => {});
      }
      return;
    }
    this.setApprovalSurface('ambient');
    if(!this.isDesktopShell())return;
    void fetch('/_desktop/window?mode=voice&id='+encodeURIComponent(id)+'&pos='+encodeURIComponent(this.effectiveAmbientPosition()),{method:'POST',headers:{'X-Jarvis-Desktop-Token':this.desktopToken}}).catch(()=>{});
  }
  switchMode(target: SentientMode, routePath?: string): void {
    this.orbPanelOpen.set(target === 'workspace');
    if (this.orbHost || !this.isDesktopShell()) {
      if (target === 'workspace' && routePath) void this.router.navigateByUrl(routePath);
      return;
    }
    if (this.isDesktopShell() && typeof fetch === 'function') {
      const headers = this.desktopToken ? { 'X-Jarvis-Desktop-Token': this.desktopToken } : undefined;
      if (target === 'ambient') {
        if (typeof location === 'undefined' || location.pathname !== '/ambient') {
          this.suppressNextHideAutoOpen = true;
        }
        this.setApprovalSurface('ambient');
        void fetch('/_desktop/window?mode=ambient&pos=' + encodeURIComponent(this.effectiveAmbientPosition()), {
          method: 'POST',
          headers,
        }).catch(() => {});
        return;
      }
      const modeQuery = routePath?.startsWith('/settings') ? 'settings' : 'workspace';
      void fetch(`/_desktop/window?mode=${modeQuery}`, { method: 'POST', headers }).catch(() => {});
      if (routePath) {
        void this.router.navigateByUrl(routePath);
      }
      return;
    }

    if (target === 'ambient') {
      void this.router.navigate(['/ambient']);
    } else {
      void this.router.navigateByUrl(routePath ?? '/');
    }
  }

  // Visibility commands are independent of the coalesced geometry queue.
  // An authenticated sync recovers any tray action that preceded bootstrap.
  trayCommand(action: 'sync' | 'dismiss' | 'attention'): void {
    if (!this.trayHost || !this.desktopToken) return;
    const revision = this.trayState()?.rev ?? 0;
    void fetch('/_desktop/window?mode=tray-' + action + '&rev=' + revision, {
      method: 'POST', headers: { 'X-Jarvis-Desktop-Token': this.desktopToken },
      signal: AbortSignal.timeout(2500),
    }).catch(() => {});
  }

  hideAmbientWindow(): void {
    this.setApprovalSurface('workspace');
    if (this.isDesktopShell() && typeof fetch === 'function') {
      const headers = this.desktopToken ? { 'X-Jarvis-Desktop-Token': this.desktopToken } : undefined;
      void fetch('/_desktop/window?mode=ambient-hide', { method: 'POST', headers }).catch(() => {});
      return;
    }
    this.switchMode('workspace');
  }

  // Queue geometry changes so a slower size request cannot undo a later logout,
  // rapid double toggle, approval or blur. Token stays in the same-origin header.
  private queueFrame(query: string): void {
    const version = ++this.frameVersion;
    this.frameQueue = this.frameQueue.then(async () => {
      if (version !== this.frameVersion || !this.orbHost) return;
      if (!this.desktopToken) await this.loadBuildMeta();
      if (!this.desktopToken || version !== this.frameVersion) return;
      await fetch('/_desktop/window?mode=' + query, {
        method: 'POST', headers: { 'X-Jarvis-Desktop-Token': this.desktopToken },
        signal: AbortSignal.timeout(2500),
      });
    }).catch(() => {});
  }

  showAuthWindow(): void {
    this.clearSession();
    if (this.orbHost) this.queueFrame('auth');
  }

  resizeAmbientWindow(width: number, height: number, position?: AmbientPosition): void {
    if (!this.owner() || !this.isDesktopShell()) return;
    const pos = encodeURIComponent(position ?? this.effectiveAmbientPosition());
    this.queueFrame(`ambient-resize&w=${width}&h=${height}&pos=${pos}`);
  }

  startAmbientDrag(): void {
    if (!this.isDesktopShell() || !this.supportsAmbientDrag() || typeof fetch !== 'function') {
      return;
    }
    const headers = this.desktopToken ? { 'X-Jarvis-Desktop-Token': this.desktopToken } : undefined;
    void fetch('/_desktop/window?mode=ambient-drag', {
      method: 'POST',
      headers,
    }).catch(() => {});
  }

  clearSession(): void {
    this.localOrbMeter.set(false);
    this.orbPanelOpen.set(false);
    this.ambientTextDraft.set('');
    this.initialized.set(false);
    this.owner.set(null);
    this.voiceSettings.set(null);
    this.speechJobs.set([]);
    this.conversations.set([]);
    this.turns.set([]);
    this.latestTask.set(null);
    this.chatThinking.set(false);
    this.lastChatError.set(false);
    this.listeningActive.set(false);
    this.audioLevel.set(null);
    this.historyDrawerOpen.set(false);
  }

  toggleHistoryDrawer(open?: boolean): void {
    this.historyDrawerOpen.update((v) => (open === undefined ? !v : open));
  }

  selectDevice(id: string): void {
    this.chosenDeviceId.set(id);
    writeStorage(STORAGE_DEVICE, id);
  }

  updateVoiceSettings(settings: VoiceSettings): void {
    this.voiceSettings.set(settings);
  }

  setSphereQuality(mode: MotionPreference): void {
    this.applyMotion(mode, true);
  }

  setThemeVariant(theme: ThemeVariant): void {
    this.applyTheme(theme, true);
  }

  setColorMode(mode: ColorModePreference): void {
    this.colorModePreference.set(mode);
    writeStorage(STORAGE_COLOR_MODE, mode);
    this.broadcast?.postMessage({ type: 'colorMode', value: mode });
  }

  toggleColorMode(): void {
    const next: ColorModePreference = this.resolvedColorMode() === 'dark' ? 'light' : 'dark';
    this.setColorMode(next);
  }

  setAmbientPosition(pos: AmbientPosition): void {
    this.applyAmbientPosition(pos, true);
  }

  setAlwaysListeningOptIn(enabled: boolean): void {
    this.alwaysListeningOptIn.set(enabled);
    writeStorage(STORAGE_ALWAYS_LISTEN, String(enabled));
    this.persistDesktopPreferences();
  }

  private applyTheme(theme: ThemeVariant, sync: boolean): void {
    this.themeVariant.set(theme);
    writeStorage(STORAGE_THEME, theme);
    if (sync) {
      this.broadcast?.postMessage({ type: 'theme', value: theme });
      this.persistDesktopPreferences();
    }
  }

  private applyMotion(mode: MotionPreference, sync: boolean): void {
    this.motionPreference.set(mode);
    writeStorage(STORAGE_MOTION, mode);
    if (sync) {
      this.broadcast?.postMessage({ type: 'motion', value: mode });
      this.persistDesktopPreferences();
    }
  }

  private effectiveAmbientPosition(): AmbientPosition {
    return effectiveAmbientPosition(this.ambientPosition(), this.supportsAmbientDrag());
  }

  private applyAmbientPosition(pos: AmbientPosition, sync: boolean): void {
    pos = effectiveAmbientPosition(pos, this.supportsAmbientDrag());
    this.ambientPosition.set(pos);
    writeStorage(STORAGE_AMBIENT_POS, pos);
    if (this.supportsAmbientDrag()) {
      writeStorage(STORAGE_AMBIENT_POS_VERSION, AMBIENT_POS_MIGRATION_VERSION);
    }
    if (sync) {
      this.broadcast?.postMessage({ type: 'ambientPosition', value: pos });
      this.persistDesktopPreferences();
    }
  }
}

function describeRunningAction(tool: ToolRequest | null): string {
  if (!tool) return 'Đang thực thi...';
  if (tool.application?.name) return `Đang mở ${tool.application.name}...`;
  const url = typeof tool.arguments?.['url'] === 'string' ? tool.arguments['url'] : '';
  if ((tool.toolCode === 'browser_open_url' || tool.toolCode === 'browser_open_in' || tool.toolCode === 'browser_open_tab') && url) {
    try {
      const host = new URL(url.startsWith('http') ? url : `https://${url}`).hostname.replace(/^www\./, '');
      return `Đang mở ${host}...`;
    } catch {
      return 'Đang mở trang web...';
    }
  }
  if (tool.toolCode === 'get_system_metrics') return 'Đang kiểm tra máy tính...';
  if (tool.toolCode === 'get_disk_information') return 'Đang kiểm tra ổ đĩa...';
  if (tool.toolCode === 'set_system_volume') return 'Đang điều chỉnh âm lượng...';
  return `Đang ${toolName(tool).toLowerCase()}...`;
}
