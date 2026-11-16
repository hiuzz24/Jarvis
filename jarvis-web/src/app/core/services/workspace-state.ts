import { DOCUMENT } from '@angular/common';
import { computed, DestroyRef, effect, inject, Injectable, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, of } from 'rxjs';

import { ToolRequest } from '../models/tool';
import { toolName } from '../models/tool-vi';
import { AuthService, Owner } from './auth-service';
import { ChatService, ProviderStatus } from './chat-service';
import { DeviceFeed } from './device-feed';
import { SpeechJob, SpeechService, VoiceSettings } from './speech-service';

export type AiVisualState = 'idle' | 'thinking' | 'executing' | 'speaking' | 'offline' | 'error';
export type SphereQualityMode = 'auto' | 'high' | 'reduced';
export type ThemeVariant = 'navy' | 'graphite';

export interface AiStateSummary {
  state: AiVisualState;
  label: string;
  detail: string;
}

const STORAGE_QUALITY = 'jarvis.ui.sphereQuality';
const STORAGE_THEME = 'jarvis.ui.theme';
const STORAGE_DEVICE = 'jarvis.ui.preferredDevice';

function readStorage(key: string): string | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage.getItem(key) : null;
  } catch {
    return null;
  }
}

function writeStorage(key: string, value: string): void {
  try {
    if (typeof localStorage !== 'undefined') localStorage.setItem(key, value);
  } catch {
    // Ignore storage quota/private mode errors.
  }
}

@Injectable({ providedIn: 'root' })
export class WorkspaceState {
  private readonly auth = inject(AuthService);
  private readonly chat = inject(ChatService);
  private readonly speech = inject(SpeechService);
  private readonly doc = inject(DOCUMENT);
  readonly feed = inject(DeviceFeed);

  readonly owner = signal<Owner | null>(null);
  readonly chosenDeviceId = signal(readStorage(STORAGE_DEVICE) ?? '');
  readonly providers = signal<ProviderStatus[]>([]);
  readonly defaultModel = signal<string>('mock-fixed');
  readonly speechConfigured = signal(false);
  readonly speechVoices = signal<{ id: string; name: string }[]>([]);
  readonly voiceSettings = signal<VoiceSettings | null>(null);
  readonly speechJobs = signal<SpeechJob[]>([]);
  readonly chatThinking = signal(false);
  readonly lastChatError = signal(false);
  readonly conversationDrawerOpen = signal(false);
  readonly focusTurnId = signal<string | null>(null);
  readonly focusToolId = signal<string | null>(null);
  readonly activeModelOverride = signal<string | null>(null);

  readonly sphereQuality = signal<SphereQualityMode>(
    (readStorage(STORAGE_QUALITY) as SphereQualityMode | null) ?? 'auto',
  );
  readonly themeVariant = signal<ThemeVariant>(
    readStorage(STORAGE_THEME) === 'graphite' ? 'graphite' : 'navy',
  );
  readonly systemReducedMotion = signal(
    typeof window !== 'undefined' && typeof window.matchMedia === 'function'
      ? window.matchMedia('(prefers-reduced-motion: reduce)').matches
      : false,
  );

  readonly effectiveSphereMode = computed<'high' | 'reduced'>(() => {
    const pref = this.sphereQuality();
    if (pref === 'reduced') return 'reduced';
    if (pref === 'high') return 'high';
    return this.systemReducedMotion() ? 'reduced' : 'high';
  });

  private readonly initialized = signal(false);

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

  readonly qwenSummary = computed(() => {
    const list = this.providers().filter((p) => p.id === 'qwen');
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

  readonly activeRunningTool = computed<ToolRequest | null>(() =>
    this.feed.toolHistory().find((t) => t.status === 'RUNNING' || t.status === 'QUEUED') ?? null,
  );

  readonly activeTools = computed(() =>
    this.feed.toolHistory().filter((t) =>
      t.status === 'QUEUED' || t.status === 'RUNNING' || t.status === 'PENDING_APPROVAL',
    ),
  );

  readonly pendingApprovalsCount = computed(() =>
    this.feed.toolHistory().filter((t) => t.status === 'PENDING_APPROVAL').length,
  );

  readonly aiState = computed<AiVisualState>(() => {
    const job = this.activeSpeechJob();
    if (job) return 'speaking';
    if (this.activeRunningTool()) {
      return 'executing';
    }
    if (this.chatThinking()) return 'thinking';
    if (!this.feed.connected()) return 'offline';
    const dev = this.selectedDevice();
    if (dev && dev.status !== 'ONLINE') return 'offline';
    if (this.latestSpeechJob()?.status === 'FAILED' || this.lastChatError()) return 'error';
    return 'idle';
  });

  readonly aiStateInfo = computed<AiStateSummary>(() => {
    const state = this.aiState();
    switch (state) {
      case 'speaking':
        return {
          state,
          label: this.activeSpeechJob()?.status === 'SPEAKING' ? 'Đang trả lời...' : 'Đang tạo giọng nói...',
          detail: 'Đang phát phản hồi qua Windows Agent.',
        };
      case 'executing': {
        const running = this.activeRunningTool();
        return {
          state,
          label: describeRunningAction(running),
          detail: 'Đang xử lý yêu cầu trên Windows.',
        };
      }
      case 'thinking':
        return {
          state,
          label: 'Đang suy nghĩ...',
          detail: 'Đang phân tích ngữ cảnh và chuẩn bị phản hồi.',
        };
      case 'offline':
        return {
          state,
          label: !this.feed.connected() ? 'Đang kết nối lại...' : 'Windows Agent đang ngoại tuyến',
          detail: !this.feed.connected()
            ? 'Đang thiết lập lại luồng sự kiện theo thời gian thực.'
            : 'Mở Windows Agent để điều khiển máy tính và phát giọng nói.',
        };
      case 'error':
        return {
          state,
          label: 'Không thể hoàn tất yêu cầu',
          detail: this.latestSpeechJob()?.status === 'FAILED'
            ? 'Âm thanh chưa phát được. Xem chi tiết trong trạng thái kết nối.'
            : 'Yêu cầu gần nhất gặp sự cố.',
        };
      default:
        return {
          state: 'idle',
          label: 'Sẵn sàng hỗ trợ bạn',
          detail: this.selectedDevice()
            ? 'Hệ thống và Windows Agent đang sẵn sàng.'
            : 'Sẵn sàng trò chuyện AI.',
        };
    }
  });

  constructor() {
    effect(() => {
      const theme = this.themeVariant();
      const root = this.doc?.documentElement;
      if (root) root.dataset['theme'] = theme;
    });

    if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
      const mql = window.matchMedia('(prefers-reduced-motion: reduce)');
      const onChange = (e: MediaQueryListEvent) => this.systemReducedMotion.set(e.matches);
      mql.addEventListener('change', onChange);
    }

    effect((onCleanup) => {
      if (!this.initialized()) return;
      this.feed.chatChange();
      const sub = this.chat.providers().pipe(catchError(() => of(null))).subscribe((res) => {
        if (res) {
          this.providers.set(res.providers);
          this.defaultModel.set(res.defaultModel);
        }
      });
      onCleanup(() => sub.unsubscribe());
    });

    effect((onCleanup) => {
      if (!this.initialized()) return;
      const deviceId = this.selectedDeviceId();
      if (!deviceId) {
        this.voiceSettings.set(null);
        return;
      }
      const sub = this.speech.settings(deviceId).pipe(catchError(() => of(null))).subscribe((s) => {
        if (s) this.voiceSettings.set(s);
      });
      onCleanup(() => sub.unsubscribe());
    });

    effect((onCleanup) => {
      if (!this.initialized()) return;
      const deviceId = this.selectedDeviceId();
      this.feed.speechChange();
      if (!deviceId) {
        this.speechJobs.set([]);
        return;
      }
      const sub = this.speech.jobs(deviceId).pipe(catchError(() => of([]))).subscribe((jobs) => {
        this.speechJobs.set(jobs);
      });
      onCleanup(() => sub.unsubscribe());
    });
  }

  initSession(destroyRef: DestroyRef): void {
    this.initialized.set(true);
    this.auth.me().pipe(takeUntilDestroyed(destroyRef), catchError(() => of(null))).subscribe((owner) => {
      if (owner) this.owner.set(owner);
    });
    this.speech.catalog().pipe(takeUntilDestroyed(destroyRef), catchError(() => of(null))).subscribe((cat) => {
      if (cat) {
        this.speechConfigured.set(cat.configured);
        this.speechVoices.set(cat.voices);
      }
    });
  }

  clearSession(): void {
    this.initialized.set(false);
    this.owner.set(null);
    this.voiceSettings.set(null);
    this.speechJobs.set([]);
    this.chatThinking.set(false);
    this.lastChatError.set(false);
    this.conversationDrawerOpen.set(false);
    this.focusTurnId.set(null);
    this.focusToolId.set(null);
  }

  toggleConversationDrawer(open?: boolean): void {
    this.conversationDrawerOpen.update((v) => (open === undefined ? !v : open));
  }

  selectDevice(id: string): void {
    this.chosenDeviceId.set(id);
    writeStorage(STORAGE_DEVICE, id);
  }

  updateVoiceSettings(settings: VoiceSettings): void {
    this.voiceSettings.set(settings);
  }

  setSphereQuality(mode: SphereQualityMode): void {
    this.sphereQuality.set(mode);
    writeStorage(STORAGE_QUALITY, mode);
  }

  setThemeVariant(theme: ThemeVariant): void {
    this.themeVariant.set(theme);
    writeStorage(STORAGE_THEME, theme);
  }
}

function describeRunningAction(tool: ToolRequest | null): string {
  if (!tool) return 'Đang thực thi...';
  if (tool.application?.name) return `Đang mở ${tool.application.name}...`;
  const url = typeof tool.arguments?.['url'] === 'string' ? tool.arguments['url'] : '';
  if ((tool.toolCode === 'browser_open_url' || tool.toolCode === 'browser_open_tab') && url) {
    try {
      const host = new URL(url.startsWith('http') ? url : `https://${url}`).hostname.replace(/^www\./, '');
      return `Đang mở ${host}...`;
    } catch {
      return 'Đang mở trang web...';
    }
  }
  if (tool.toolCode === 'get_system_metrics') return 'Đang kiểm tra máy tính...';
  if (tool.toolCode === 'get_disk_information') return 'Đang kiểm tra dung lượng ổ đĩa...';
  if (tool.toolCode === 'set_system_volume') return 'Đang điều chỉnh âm lượng...';
  return `Đang ${toolName(tool).toLowerCase()}...`;
}
