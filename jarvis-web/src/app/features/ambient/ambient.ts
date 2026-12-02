import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  HostListener,
  inject,
  OnDestroy,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize } from 'rxjs';

import { VoiceSessionService } from '../../core/services/voice-session-service';
import { ToolService } from '../../core/services/tool-service';
import { ChatService } from '../../core/services/chat-service';
import { toolHttpError } from '../../core/models/tool-vi';
import { AmbientVisualState, WorkspaceState } from '../../core/services/workspace-state';
import { JarvisIcon } from '../../shared/icon';
import { ChibiAvatarState, NexaChibiAvatarComponent } from '../../shared/chibi-avatar';
import { SpeechService } from '../../core/services/speech-service';

export type AmbientSurfaceState =
  | AmbientVisualState
  | 'cloud_consent'
  | 'cancelled'
  | 'hidden';

interface AmbientBoxSize {
  w: number;
  h: number;
}

const AMBIENT_SIZES: Record<AmbientVisualState, AmbientBoxSize> = {
  idle: { w: 384, h: 154 },
  listening: { w: 384, h: 154 },
  thinking: { w: 384, h: 154 },
  executing: { w: 384, h: 154 },
  speaking: { w: 384, h: 154 },
  completion: { w: 384, h: 154 },
  partial: { w: 384, h: 162 },
  waiting_approval: { w: 408, h: 186 },
  error: { w: 384, h: 154 },
  offline: { w: 384, h: 154 },
};

@Component({
  selector: 'nexa-ambient',
  imports: [JarvisIcon, NexaChibiAvatarComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      class="ambient-stage"
      [attr.data-ambient-state]="effectiveState()"
      [attr.data-assistant-phase]="state.assistantPhase()"
      (mouseenter)="hovered.set(true)"
      (mouseleave)="hovered.set(false)"
      lang="vi">
      <!-- Component 1: Full-body transparent NEXA Chibi character (no card, no border, no opaque box) -->
      <nexa-chibi-avatar
        class="companion-avatar"
        [state]="avatarState()"
        [reduced]="state.reducedMotion()"
        [paused]="avatarPaused()"
        [audioLevel]="state.audioLevel()"
        [heightPx]="146"
        data-tauri-drag-region />

      <!-- Component 2: One compact floating conversation surface beside Chibi -->
      <section
        class="companion-surface nx-glass"
        [attr.data-surface-tone]="effectiveState()"
        [attr.aria-label]="surfaceAriaLabel()"
        data-tauri-drag-region>
        <header class="surface-head" data-tauri-drag-region>
          <div class="head-status">
            <span class="status-dot" [attr.data-tone]="effectiveState()" aria-hidden="true"></span>
            <span class="state-label">{{ stateBadgeLabel() }}</span>
          </div>

          <div class="head-actions">
            @switch (effectiveState()) {
              @case ('idle') {
                <button
                  type="button"
                  class="icon-btn idle-trigger"
                  (click)="startListening()"
                  aria-label="Kích hoạt trợ lý giọng nói NEXA"
                  title="Nói với NEXA">
                  <jarvis-icon name="mic" [size]="13" />
                </button>
                <button
                  type="button"
                  class="icon-btn idle-expand"
                  (click)="openWorkspace()"
                  aria-label="Mở Workspace"
                  title="Mở Workspace">
                  <jarvis-icon name="expand" [size]="12" />
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeAmbient()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('listening') {
                <button
                  type="button"
                  class="icon-btn active-mic"
                  (click)="stopListening()"
                  aria-label="Hủy ghi âm"
                  title="Hủy ghi âm (Esc)">
                  <jarvis-icon name="mic" [size]="13" />
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeAmbient()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('thinking') {
                <button
                  type="button"
                  class="link-danger"
                  (click)="cancelActive()">
                  Hủy
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeAmbient()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('executing') {
                @if (stepProgress(); as prog) {
                  <span class="step-ratio">{{ prog.done }}/{{ prog.total }}</span>
                }
                <button
                  type="button"
                  class="link-danger"
                  (click)="cancelActive()">
                  Hủy
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeAmbient()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('speaking') {
                <button
                  type="button"
                  class="pill-mini-btn"
                  (click)="stopSpeaking()"
                  [disabled]="busyAction()">
                  Dừng nói
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeAmbient()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('completion') {
                <button
                  type="button"
                  class="icon-btn idle-expand"
                  (click)="openWorkspace()"
                  aria-label="Mở Workspace"
                  title="Mở Workspace">
                  <jarvis-icon name="expand" [size]="12" />
                </button>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeCompletedAmbient()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('waiting_approval') {
                <span class="approval-shield" aria-hidden="true">
                  <jarvis-icon name="shield" [size]="13" />
                </span>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeAmbient()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @case ('cloud_consent') {
                <span class="approval-shield" aria-hidden="true">
                  <jarvis-icon name="shield" [size]="13" />
                </span>
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeAmbient()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
              @default {
                <button
                  type="button"
                  class="icon-btn"
                  (click)="closeAmbient()"
                  aria-label="Đóng Ambient"
                  title="Đóng">
                  <jarvis-icon name="x" [size]="13" />
                </button>
              }
            }
          </div>
        </header>

        <div class="surface-body" aria-live="polite">
          @if (voice.pending()) {
            <p class="surface-copy line-clamp-2">
              @if (state.liveTranscript()) {
                “{{ state.liveTranscript() }}”
              } @else {
                Transcript đã sẵn sàng gửi AI.
              }
            </p>
            <p class="surface-sub">{{ voice.notice() || 'Cần Cloud Consent trước khi gửi AI.' }}</p>
            <div class="surface-actions">
              <button
                type="button"
                class="j-btn ghost sm"
                (click)="voice.cancel()">
                Hủy
              </button>
              <button
                type="button"
                class="j-btn sm"
                (click)="voice.confirm()">
                Đồng ý gửi Cloud AI
              </button>
            </div>
          } @else {
            @switch (effectiveState()) {
              @case ('idle') {
                <p class="surface-copy line-clamp-1">“Hey Nexa” — Sẵn sàng hỗ trợ bạn.</p>
              }

              @case ('listening') {
                <p class="surface-copy line-clamp-2">
                  @if (state.liveTranscript()) {
                    “{{ state.liveTranscript() }}”
                  } @else if (micNotice()) {
                    {{ micNotice() }}
                  } @else {
                    {{ voice.notice() || 'Đang nhận dạng tiếng Việt offline...' }}
                  }
                </p>
                <div class="activity-bar" aria-hidden="true">
                  <div class="activity-fill listening"></div>
                </div>
              }

              @case ('thinking') {
                <p class="surface-copy line-clamp-1">Đang phân tích ngữ cảnh...</p>
                <div class="activity-bar" aria-hidden="true">
                  <div class="activity-fill indeterminate"></div>
                </div>
              }

              @case ('executing') {
                <p class="surface-copy line-clamp-1">{{ state.aiStateInfo().label }}</p>
                <div class="activity-bar" aria-hidden="true">
                  <div
                    class="activity-fill"
                    [class.indeterminate]="!stepProgress()"
                    [style.width.%]="stepProgress()?.percent ?? 55"></div>
                </div>
                <p class="surface-sub line-clamp-1">{{ execSubtext() }}</p>
              }

              @case ('speaking') {
                <p class="surface-copy line-clamp-2">{{ spokenPreview() }}</p>
              }

              @case ('completion') {
                <p class="surface-copy line-clamp-2">{{ outcomeHeadline() }}</p>
                <div class="surface-actions">
                  <button type="button" class="pill-mini-btn" (click)="dismissOutcome()">Xong</button>
                </div>
              }

              @case ('partial') {
                <p class="surface-copy line-clamp-2">{{ partialMessage() }}</p>
                <div class="surface-actions">
                  <button type="button" class="link-muted" (click)="dismissOutcome()">Bỏ qua</button>
                  <button type="button" class="pill-mini-btn" (click)="openWorkspace()">Mở Workspace</button>
                </div>
              }

              @case ('waiting_approval') {
                @if (state.pendingApproval(); as req) {
                  <p class="surface-copy line-clamp-2">{{ approvalDescription(req) }}</p>
                  <div class="approval-scope line-clamp-1">Thiết bị: {{ req.deviceName }} · {{ req.toolCode }}</div>
                  @if (actionError()) {
                    <p class="surface-err line-clamp-1" role="alert">{{ actionError() }}</p>
                  }
                  <div class="surface-actions">
                    <button
                      type="button"
                      class="j-btn ghost sm"
                      (click)="decideApproval(req.approval!.id, false)"
                      [disabled]="busyAction()">
                      Từ chối
                    </button>
                    <button
                      type="button"
                      class="j-btn sm"
                      (click)="decideApproval(req.approval!.id, true)"
                      [disabled]="busyAction()">
                      Cho phép
                    </button>
                  </div>
                }
              }

              @case ('cancelled') {
                <p class="surface-copy line-clamp-1">Đã hủy phiên ghi âm giọng nói.</p>
                <div class="surface-actions">
                  <button type="button" class="pill-mini-btn" (click)="startListening()">Nói lại</button>
                </div>
              }

              @case ('error') {
                <p class="surface-copy line-clamp-2">{{ state.aiStateInfo().detail }}</p>
                <div class="surface-actions">
                  <button type="button" class="link-muted" (click)="openWorkspace()">Workspace</button>
                  <button type="button" class="pill-mini-btn" (click)="retryListening()">Thử lại</button>
                </div>
              }

              @case ('offline') {
                <p class="surface-copy line-clamp-2">{{ state.aiStateInfo().detail }}</p>
                <div class="surface-actions">
                  <button type="button" class="pill-mini-btn" (click)="openWorkspace()">Mở Workspace</button>
                </div>
              }

              @default {
                <p class="surface-copy line-clamp-1">Đang đồng bộ trạng thái trợ lý…</p>
              }
            }
          }
        </div>
      </section>
    </div>
  `,
  styles: `
    :host {
      display: flex;
      align-items: flex-end;
      justify-content: center;
      width: 100%;
      height: 100%;
      background: transparent;
      overflow: hidden;
    }

    .ambient-stage {
      width: 100%;
      max-width: 408px;
      height: 100%;
      display: flex;
      align-items: center;
      gap: 0.15rem;
      padding: 0.15rem 0.35rem 0.2rem 0.15rem;
      background: transparent;
    }

    .companion-avatar {
      align-self: flex-end;
      margin: 0 -4px -2px 0;
      z-index: 2;
    }

    .companion-surface {
      flex: 1;
      min-width: 0;
      min-height: 0;
      height: auto;
      max-height: 100%;
      align-self: center;
      border-radius: 0.9rem;
      padding: 0.5rem 0.7rem;
      display: flex;
      flex-direction: column;
      gap: 0.26rem;
      border: 1px solid rgba(232, 213, 181, 0.22);
      background:
        radial-gradient(circle at 14% 0%, rgba(232, 213, 181, 0.09), transparent 60%),
        rgba(15, 16, 20, 0.96);
      backdrop-filter: blur(18px);
      -webkit-backdrop-filter: blur(18px);
      box-shadow:
        0 10px 24px -4px rgba(0, 0, 0, 0.8),
        0 0 0 1px rgba(0, 0, 0, 0.45);
    }

    .companion-surface[data-surface-tone="listening"],
    .companion-surface[data-surface-tone="speaking"] {
      border-color: rgba(217, 138, 108, 0.34);
    }

    .companion-surface[data-surface-tone="waiting_approval"],
    .companion-surface[data-surface-tone="cloud_consent"],
    .companion-surface[data-surface-tone="partial"] {
      border-color: rgba(232, 213, 181, 0.36);
    }

    .companion-surface[data-surface-tone="completion"] {
      border-color: rgba(126, 144, 134, 0.42);
    }

    .companion-surface[data-surface-tone="error"] {
      border-color: rgba(248, 113, 113, 0.36);
    }

    .surface-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.5rem;
    }

    .head-status {
      display: inline-flex;
      align-items: center;
      gap: 0.4rem;
      min-width: 0;
    }

    .status-dot {
      width: 7px;
      height: 7px;
      border-radius: 9999px;
      background: #7e9086;
      flex-shrink: 0;
    }

    .status-dot[data-tone="idle"],
    .status-dot[data-tone="completion"] {
      background: #34d399;
      box-shadow: 0 0 8px rgba(52, 211, 153, 0.45);
    }

    .status-dot[data-tone="listening"],
    .status-dot[data-tone="speaking"] {
      background: #d98a6c;
      box-shadow: 0 0 8px rgba(217, 138, 108, 0.55);
    }

    .status-dot[data-tone="waiting_approval"],
    .status-dot[data-tone="cloud_consent"],
    .status-dot[data-tone="partial"],
    .status-dot[data-tone="offline"] {
      background: #fbbf24;
    }

    .status-dot[data-tone="thinking"],
    .status-dot[data-tone="executing"] {
      background: var(--nx-cyan, #90d1df);
    }

    .status-dot[data-tone="error"] {
      background: #f87171;
    }

    .state-label {
      font-family: var(--nx-font-display);
      font-size: 0.66rem;
      font-weight: 600;
      letter-spacing: 0.06em;
      text-transform: uppercase;
      color: #e8d5b5;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .head-actions {
      display: inline-flex;
      align-items: center;
      gap: 0.25rem;
      flex-shrink: 0;
    }

    .icon-btn {
      width: 24px;
      height: 24px;
      display: inline-grid;
      place-items: center;
      border: 1px solid rgba(255, 255, 255, 0.08);
      border-radius: 9999px;
      background: rgba(255, 255, 255, 0.04);
      color: var(--nx-text-secondary);
      cursor: pointer;
    }

    .icon-btn:hover {
      background: rgba(232, 213, 181, 0.14);
      color: var(--nx-text);
    }

    .icon-btn.active-mic {
      border-color: rgba(217, 138, 108, 0.45);
      background: rgba(217, 138, 108, 0.18);
      color: #ffdbce;
    }

    .surface-body {
      display: flex;
      flex-direction: column;
      gap: 0.26rem;
      min-width: 0;
    }

    .surface-copy {
      margin: 0;
      font-size: 0.78rem;
      line-height: 1.36;
      font-weight: 450;
      color: #f6f3ee;
      overflow-wrap: anywhere;
    }

    .surface-sub,
    .approval-scope {
      margin: 0;
      font-size: 0.67rem;
      line-height: 1.3;
      color: rgba(232, 225, 213, 0.78);
    }

    .approval-scope {
      font-family: var(--nx-font-mono);
    }

    .surface-err {
      margin: 0;
      font-size: 0.68rem;
      color: #fecaca;
    }

    .surface-foot {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.45rem;
      padding-top: 0.1rem;
    }

    .surface-actions {
      display: flex;
      justify-content: flex-end;
      align-items: center;
      gap: 0.45rem;
      padding-top: 0.1rem;
    }

    .activity-bar {
      height: 3px;
      border-radius: 9999px;
      background: rgba(255, 255, 255, 0.08);
      overflow: hidden;
    }

    .activity-fill {
      height: 100%;
      border-radius: 9999px;
      background: linear-gradient(90deg, #e8d5b5, #d98a6c);
      transition: width 260ms ease;
    }

    .activity-fill.listening {
      width: 68%;
    }

    .activity-fill.indeterminate {
      width: 55%;
      opacity: 0.85;
    }

    .step-ratio {
      font-family: var(--nx-font-mono);
      font-size: 0.68rem;
      color: var(--nx-text-muted);
    }

    .approval-shield {
      color: #e8d5b5;
      display: inline-grid;
      place-items: center;
    }

    .pill-mini-btn {
      border: 1px solid rgba(232, 213, 181, 0.24);
      border-radius: 0.5rem;
      padding: 0.2rem 0.55rem;
      background: rgba(232, 213, 181, 0.12);
      color: #f4e0c0;
      font-size: 0.69rem;
      font-weight: 540;
      white-space: nowrap;
      flex-shrink: 0;
      cursor: pointer;
    }

    .pill-mini-btn:hover:not(:disabled) {
      background: rgba(232, 213, 181, 0.2);
    }

    .link-muted,
    .link-accent,
    .link-danger {
      border: 0;
      background: transparent;
      padding: 0.1rem 0.25rem;
      font-size: 0.69rem;
      white-space: nowrap;
      cursor: pointer;
    }

    .link-muted { color: var(--nx-text-muted); }
    .link-muted:hover { color: var(--nx-text); }
    .link-accent { color: #e8d5b5; font-weight: 520; }
    .link-accent:hover { text-decoration: underline; }
    .link-danger { color: var(--nx-text-muted); }
    .link-danger:hover { color: #fca5a5; }

    .line-clamp-1 {
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .line-clamp-2,
    .line-clamp-3 {
      display: -webkit-box;
      -webkit-box-orient: vertical;
      overflow: hidden;
    }

    .line-clamp-2 { -webkit-line-clamp: 2; }
    .line-clamp-3 { -webkit-line-clamp: 3; }
  `,
})
export class SentientAmbientComponent implements OnDestroy {
  private readonly tools = inject(ToolService);
  private readonly chatApi = inject(ChatService);
  private readonly speech = inject(SpeechService);
  private readonly destroyRef = inject(DestroyRef);
  readonly voice = inject(VoiceSessionService);
  readonly state = inject(WorkspaceState);

  readonly hovered = signal(false);
  readonly busyAction = signal(false);
  readonly actionError = signal('');
  readonly micNotice = signal('');
  private readonly awakening = signal(false);

  private completionTimer: ReturnType<typeof setTimeout> | null = null;
  private awakenTimer: ReturnType<typeof setTimeout> | null = null;
  private previousVisible = false;

  readonly ambientState = this.state.ambientState;

  readonly effectiveState = computed<AmbientSurfaceState>(() => {
    if (!this.state.nativeVisible() && this.state.isDesktopShell()) {
      return 'hidden';
    }
    if (this.voice.pending()) {
      return 'cloud_consent';
    }
    if (this.state.voiceCancelled() && this.ambientState() === 'idle') {
      return 'cancelled';
    }
    return this.ambientState();
  });

  readonly avatarPaused = computed(
    () => !this.state.nativeVisible() && this.state.isDesktopShell(),
  );

  readonly avatarState = computed<ChibiAvatarState>(() => {
    if (this.avatarPaused()) return 'hidden';
    if (this.awakening()) return 'awakening';
    const eff = this.effectiveState();
    if (eff === 'cloud_consent') return 'cloud_consent';
    if (eff === 'cancelled') return 'cancelled';
    return eff;
  });

  readonly stepProgress = computed(() => {
    const task = this.state.latestTask();
    if (!task?.steps?.length) return null;
    const total = task.steps.length;
    const done = task.steps.filter((s) => s.state === 'SUCCEEDED').length;
    const percent = Math.round((done / total) * 100);
    return { done, total, percent };
  });

  readonly stateBadgeLabel = computed(() => {
    switch (this.effectiveState()) {
      case 'listening':
        return 'Đang lắng nghe…';
      case 'cloud_consent':
        return 'Xác nhận Cloud AI';
      case 'thinking':
        return 'Đang suy nghĩ…';
      case 'executing':
        return 'Đang thực thi';
      case 'waiting_approval':
        return 'Yêu cầu xác nhận';
      case 'speaking':
        return 'Đang nói';
      case 'completion':
        return 'Hoàn tất tác vụ';
      case 'partial':
        return 'Hoàn tất một phần';
      case 'cancelled':
        return 'Đã hủy ghi âm';
      case 'error':
        return 'Không thể hoàn tất';
      case 'offline':
        return !this.state.feed.connected() ? 'Chưa kết nối máy chủ' : 'Agent ngoại tuyến';
      case 'hidden':
        return 'Đang ẩn';
      default:
        return 'Chế độ chờ';
    }
  });

  readonly surfaceAriaLabel = computed(
    () => `NEXA Ambient — ${this.stateBadgeLabel()}`,
  );

  constructor() {
    void this.syncDesktopAmbientVisibility();
    effect(() => {
      const visibleNow = this.state.nativeVisible();
      if (visibleNow && !this.previousVisible && !this.state.reducedMotion()) {
        this.triggerAwakening();
      }
      this.previousVisible = visibleNow;
    });

    effect(() => {
      const eff = this.effectiveState();
      const s = this.ambientState();
      const base = AMBIENT_SIZES[s];
      const transcript = this.state.liveTranscript();
      const longText = (eff === 'listening' || eff === 'speaking') && transcript.length > 90;
      const targetW = eff === 'waiting_approval' || eff === 'cloud_consent' || longText ? 408 : base.w;
      const targetH =
        eff === 'waiting_approval' || eff === 'cloud_consent'
          ? 186
          : longText
            ? 172
            : base.h;
      this.state.resizeAmbientWindow(targetW, targetH);

      if (this.completionTimer) {
        clearTimeout(this.completionTimer);
        this.completionTimer = null;
      }
      if (s === 'completion' && !this.hovered() && !this.voice.pending()) {
        const turnId = this.state.latestTurn()?.id ?? null;
        this.completionTimer = setTimeout(() => {
          this.state.dismissAmbientOutcome(turnId);
          this.state.hideAmbientWindow();
        }, 3200);
      }
    });
  }

  ngOnDestroy(): void {
    if (this.completionTimer) clearTimeout(this.completionTimer);
    if (this.awakenTimer) clearTimeout(this.awakenTimer);
  }

  private async syncDesktopAmbientVisibility(): Promise<void> {
    if (typeof fetch !== 'function' || typeof window === 'undefined') return;
    try {
      const res = await fetch('/_desktop/version', { cache: 'no-store' });
      if (res.headers.get('x-jarvis-desktop-shell') !== '1') return;
      const vis = res.headers.get('x-jarvis-ambient-visible');
      if (vis === '1') {
        window.dispatchEvent(new CustomEvent('nexa-window-visibility', { detail: true }));
      } else if (vis === '0') {
        window.dispatchEvent(new CustomEvent('nexa-window-visibility', { detail: false }));
      }
    } catch {
      // Browser mode fallback
    }
  }

  private triggerAwakening(): void {
    this.awakening.set(true);
    if (this.awakenTimer) clearTimeout(this.awakenTimer);
    this.awakenTimer = setTimeout(() => {
      this.awakening.set(false);
    }, 380);
  }

  @HostListener('window:keydown', ['$event'])
  onKeyDown(event: KeyboardEvent): void {
    if (event.key !== 'Escape') return;
    if (this.state.listeningActive()) {
      this.stopListening();
      return;
    }
    this.closeAmbient();
  }

  closeAmbient(): void {
    this.state.voiceCancelled.set(false);
    this.state.lastChatError.set(false);
    this.state.lastChatErrorMessage.set('');
    if (this.state.listeningActive()) {
      this.voice.cancel();
      this.state.voiceCancelled.set(false);
      this.state.audioLevel.set(null);
    }
    if (this.state.isDesktopShell()) {
      this.state.hideAmbientWindow();
      return;
    }
    this.openWorkspace();
  }

  closeCompletedAmbient(): void {
    this.dismissOutcome();
    this.closeAmbient();
  }

  retryListening(): void {
    this.state.lastChatError.set(false);
    this.state.lastChatErrorMessage.set('');
    this.startListening();
  }

  startListening(): void {
    this.state.setApprovalSurface('ambient');
    this.voice.start();
  }

  stopListening(): void {
    this.voice.cancel();
    this.state.audioLevel.set(null);
  }

  openWorkspace(): void {
    this.stopListening();
    this.state.switchMode('workspace', '/');
  }

  execSubtext(): string {
    const task = this.state.latestTask();
    if (task?.input) return task.input;
    return 'Tác vụ đang chạy trên Windows Agent';
  }

  spokenPreview(): string {
    const turn = this.state.latestTurn();
    const raw = (turn?.reply ?? turn?.toolResult ?? 'Đang phát phản hồi bằng giọng nói...').trim();
    return raw.replace(/[*`#]/g, '');
  }

  outcomeHeadline(): string {
    const turn = this.state.latestTurn();
    const req = turn?.tool;
    if (req?.toolCode === 'browser_open_in' && req.execution?.output?.['launchPid']) return 'Đã gửi URL tới trình duyệt';
    if (req?.application?.name) return `Đã mở ${req.application.name}`;
    if (turn?.toolResult?.trim()) return turn.toolResult.trim().slice(0, 72);
    return 'Đã hoàn tất yêu cầu';
  }

  partialMessage(): string {
    const turn = this.state.latestTurn();
    const text = turn?.toolResult ?? turn?.reply ?? '';
    return text.trim() || 'Đã mở video nhưng chưa xác minh được video đang phát.';
  }

  approvalDescription(req: NonNullable<ReturnType<WorkspaceState['pendingApproval']>>): string {
    if (req.toolCode === 'set_system_volume' && req.arguments?.['percent'] !== undefined) {
      return `NEXA muốn điều chỉnh âm lượng thành ${req.arguments['percent']}%.`;
    }
    if (req.toolCode === 'youtube_entities') {
      const q = req.arguments?.['query'] ?? req.arguments?.['channel'];
      return q ? `NEXA muốn tìm và đọc kết quả YouTube cho “${q}”.` : 'NEXA muốn tìm kiếm công khai trên YouTube.';
    }
    if (req.toolCode === 'browser_open_in') {
      const browser = req.arguments?.['browser'] ?? 'trình duyệt';
      return `NEXA muốn mở liên kết đã xác minh trên ${browser}.`;
    }
    if (req.application?.name) {
      return `NEXA muốn mở ứng dụng ${req.application.name}.`;
    }
    return `NEXA muốn thực thi tác vụ ${req.toolCode}.`;
  }

  cancelActive(): void {
    const activeTurn = this.state.turns().find((t) => t.status === 'QUEUED' || t.status === 'RUNNING');
    if (!activeTurn || this.busyAction()) {
      this.state.chatThinking.set(false);
      return;
    }
    this.busyAction.set(true);
    this.chatApi
      .cancel(activeTurn.id)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.busyAction.set(false)),
      )
      .subscribe({
        next: () => this.state.chatThinking.set(false),
        error: () => this.state.chatThinking.set(false),
      });
  }

  stopSpeaking(): void {
    const devId = this.state.selectedDeviceId();
    if (!devId || this.busyAction()) return;
    this.busyAction.set(true);
    this.speech
      .stop(devId)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.busyAction.set(false)),
      )
      .subscribe();
  }

  decideApproval(approvalId: string, allow: boolean): void {
    if (this.busyAction()) return;
    this.busyAction.set(true);
    this.actionError.set('');
    this.tools
      .decide(approvalId, allow)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.busyAction.set(false)),
      )
      .subscribe({
        error: (err: unknown) => this.actionError.set(toolHttpError(err, 'Không lưu được quyết định.')),
      });
  }

  dismissOutcome(): void {
    this.state.dismissAmbientOutcome(this.state.latestTurn()?.id ?? null);
  }

  dismissError(): void {
    this.state.lastChatError.set(false);
    this.state.lastChatErrorMessage.set('');
    if (this.state.isDesktopShell()) {
      this.state.hideAmbientWindow();
    }
  }

  dismissCancelled(): void {
    this.state.voiceCancelled.set(false);
    if (this.state.isDesktopShell()) {
      this.state.hideAmbientWindow();
    }
  }
}
