import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize } from 'rxjs';

import { requestError } from '../../core/services/auth-service';
import { SpeechService, speechError, speechStatus } from '../../core/services/speech-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { JarvisIcon } from '../../shared/icon';

@Component({
  selector: 'jarvis-voice-controls',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="voice-bar" [class.speaking]="isSpeaking()" [class.failed]="isFailed()" aria-label="Phản hồi giọng nói NEXA">
      <div class="voice-left">
        @if (isSpeaking()) {
          <div class="wave" aria-hidden="true">
            <span></span><span></span><span></span><span></span>
          </div>
        } @else if (isLoading()) {
          <span class="pulse-dot" aria-hidden="true"></span>
        } @else {
          <jarvis-icon name="speaker" [size]="16" />
        }

        <div class="voice-info">
          <div class="voice-top">
            <span class="j-badge" [class]="voiceEnabled() ? 'success' : ''">
              {{ !state.speechConfigured() ? 'Chưa cấu hình giọng đọc' : voiceEnabled() ? 'Giọng nói đang bật' : 'Giọng nói đang tắt' }}
            </span>
            @if (voiceName(); as vName) {
              <span class="voice-name">{{ vName }}</span>
            }
          </div>
          <span class="voice-status" role="status">{{ statusText() }}</span>
        </div>
      </div>

      <div class="voice-actions">
        @if (replayTurnId() && voiceEnabled()) {
          <button
            type="button"
            class="j-btn secondary sm"
            (click)="replay()"
            [disabled]="!device() || busy()">
            <jarvis-icon name="play" [size]="13" />
            Phát lại
          </button>
        }
        <button
          type="button"
          class="j-btn secondary sm"
          (click)="stop()"
          [disabled]="!device() || busy()">
          <jarvis-icon name="stop" [size]="13" />
          Dừng nói
        </button>
      </div>
    </div>

    @if (error()) {
      <p class="voice-error" role="alert">{{ error() }}</p>
    }
  `,
  styles: `
    .voice-bar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: var(--nx-space-3);
      padding: var(--nx-space-3);
      border: 1px solid var(--nx-border-subtle);
      border-radius: var(--nx-radius-md);
      background: var(--nx-bg-subtle);
      font-size: var(--nx-text-xs);
    }

    .voice-bar.speaking {
      border-color: var(--nx-info);
      background: var(--nx-info-subtle);
    }

    .voice-bar.failed {
      border-color: var(--nx-danger);
    }

    .voice-left {
      display: flex;
      align-items: center;
      gap: var(--nx-space-3);
      min-width: 0;
      flex: 1;
    }

    .voice-left jarvis-icon {
      color: var(--nx-accent);
    }

    .voice-info {
      display: grid;
      gap: 2px;
      min-width: 0;
    }

    .voice-top {
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
      flex-wrap: wrap;
    }

    .voice-name {
      color: var(--nx-muted);
    }

    .voice-status {
      color: var(--nx-text);
      overflow-wrap: anywhere;
    }

    .voice-actions {
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
    }

    .voice-error {
      margin: var(--nx-space-2) 0 0;
      color: var(--nx-danger);
      font-size: var(--nx-text-xs);
    }

    .pulse-dot {
      width: 10px;
      height: 10px;
      border-radius: 50%;
      background: var(--nx-accent);
      animation: voice-pulse 1s ease-in-out infinite;
    }

    .wave {
      display: flex;
      align-items: center;
      gap: 3px;
      height: 16px;
    }

    .wave span {
      width: 3px;
      height: 6px;
      border-radius: 99px;
      background: var(--nx-info);
      animation: voice-wave 0.8s ease-in-out infinite;
    }

    .wave span:nth-child(2) { animation-delay: 0.12s; }
    .wave span:nth-child(3) { animation-delay: 0.24s; }
    .wave span:nth-child(4) { animation-delay: 0.36s; }

    @keyframes voice-wave {
      0%, 100% { transform: scaleY(0.5); }
      50% { transform: scaleY(1.8); }
    }

    @keyframes voice-pulse {
      0%, 100% { opacity: 0.45; transform: scale(0.9); }
      50% { opacity: 1; transform: scale(1.2); }
    }

    @media (prefers-reduced-motion: reduce) {
      .pulse-dot,
      .wave span {
        animation: none;
      }
    }

    @media (forced-colors: active) {
      .voice-bar {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class VoiceControls {
  private readonly api = inject(SpeechService);
  private readonly destroy = inject(DestroyRef);
  readonly state = inject(WorkspaceState);

  readonly device = input.required<string>();
  readonly replayTurnId = input<string | null>(null);

  readonly busy = signal(false);
  readonly error = signal('');

  readonly latestJob = computed(() => this.state.latestSpeechJob());
  readonly isSpeaking = computed(() => this.latestJob()?.status === 'SPEAKING');
  readonly isLoading = computed(() => {
    const status = this.latestJob()?.status;
    return status === 'QUEUED' || status === 'SYNTHESIZING' || status === 'SENDING' || status === 'RECEIVING';
  });
  readonly isFailed = computed(() => this.latestJob()?.status === 'FAILED');

  readonly voiceEnabled = computed(
    () => this.state.speechConfigured() && (this.state.voiceSettings()?.enabled ?? false),
  );

  readonly voiceName = computed(() => {
    const id = this.state.voiceSettings()?.voice;
    if (!id) return '';
    return this.state.speechVoices().find((v) => v.id === id)?.name ?? id;
  });

  readonly statusText = computed(() => {
    const job = this.latestJob();
    if (!job) return 'Chưa có phản hồi âm thanh';
    if (job.status === 'FAILED' && job.errorCode) {
      return speechError(job.errorCode);
    }
    return speechStatus(job);
  });

  stop(): void {
    const dev = this.device();
    if (!dev || this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.api
      .stop(dev)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        error: (err: unknown) => this.error.set(requestError(err, 'Không thể dừng âm thanh.')),
      });
  }

  replay(): void {
    const dev = this.device();
    const turnId = this.replayTurnId();
    if (!dev || !turnId || this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.api
      .replay(dev, turnId)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        error: (err: unknown) =>
          this.error.set(
            requestError(err, 'Không còn âm thanh đã tạo. Hãy bật phản hồi giọng nói và thử lại với câu gần nhất.'),
          ),
      });
  }
}
