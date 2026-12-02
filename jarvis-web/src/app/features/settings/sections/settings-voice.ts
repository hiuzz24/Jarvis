import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, signal } from '@angular/core';
import {
  alwaysListeningWarning,
  buildVoiceChecklist,
  voskBadge,
} from '../../../core/settings/voice-status-model';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';

import { requestError } from '../../../core/services/auth-service';
import { SpeechService, VoiceSettings } from '../../../core/services/speech-service';
import { VoiceSessionService } from '../../../core/services/voice-session-service';
import { WorkspaceState } from '../../../core/services/workspace-state';
import { NexaSettingsRowComponent, NexaSwitchComponent } from '../../../shared/ui/nexa-settings-row';
import { VoiceControls } from '../voice-controls';

@Component({
  selector: 'nexa-settings-voice',
  imports: [FormsModule, NexaSettingsRowComponent, NexaSwitchComponent, RouterLink, VoiceControls],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="section-stack" lang="vi" aria-label="Giọng nói">
      @if (notice()) {
        <p class="banner ok" role="status">{{ notice() }}</p>
      }
      @if (error()) {
        <p class="banner err" role="alert">{{ error() }}</p>
      }

      <div class="settings-card">
        <nexa-settings-row
          title="Nghe lệnh gọi &quot;Nexa&quot; liên tục"
          description="Dùng mô hình ngoại tuyến trên Windows Agent; chỉ bật khi Owner chủ động cho phép."
          [badge]="voiceSession.enabled() ? 'Đang bật' : 'Đang tắt'"
          [badgeTone]="voiceSession.enabled() ? 'info' : ''">
          <nexa-switch
            ariaLabel="Cho phép nghe lệnh gọi Nexa liên tục"
            [checked]="voiceSession.enabled()"
            (checkedChange)="voiceSession.configure($event, voiceSession.background())" />
        </nexa-settings-row>

        <nexa-settings-row
          title="Nghe giọng nói khi chạy nền"
          description="Cho phép microphone tiếp tục lắng nghe lệnh gọi trên Windows khi ẩn cửa sổ chính (quyền mic riêng, không tự bật theo chế độ chạy nền của ứng dụng)."
          [badge]="voiceSession.background() ? 'Đang bật' : 'Đang tắt'">
          <nexa-switch
            ariaLabel="Nghe giọng nói khi chạy nền"
            [checked]="voiceSession.background()"
            (checkedChange)="voiceSession.configure(voiceSession.enabled(), $event)" />
        </nexa-settings-row>

        @if (listeningWarning()) {
          <p class="status-note warn" role="status">{{ listeningWarning() }}</p>
        }

        <nexa-settings-row
          title="Nhận dạng tiếng Việt ngoại tuyến (Vosk)"
          description="Agent cần mô hình giọng nói tiếng Việt cục bộ; chỉ nhận dạng sau kích hoạt và báo lỗi rõ nếu thiếu mô hình."
          [badge]="vosk().badge"
          [badgeTone]="vosk().tone" />

        @if (voiceSession.notice()) {
          <p class="status-note" role="status">{{ voiceSession.notice() }}</p>
        }
      </div>

      @if (deviceId()) {
        <div class="settings-card" aria-label="Tình trạng nhận diện giọng nói">
          <h3 class="card-title">Tình trạng nhận diện giọng nói</h3>
          <ul class="checklist">
            @for (item of checklist(); track item.id) {
              <li [attr.data-tone]="item.tone">
                <span class="dot" aria-hidden="true"></span>
                <span class="item-text">
                  <strong>{{ item.label }}</strong>
                  @if (item.hint) {
                    <span class="hint">{{ item.hint }}</span>
                  }
                </span>
              </li>
            }
          </ul>
          <div class="row-actions">
            <button class="nx-btn secondary sm" type="button" (click)="tryRecognition()">Thử nhận dạng</button>
          </div>
          @if (state.listeningActive()) {
            <p class="status-note" role="status">Đang nghe… {{ state.liveTranscript() }}</p>
          } @else if (tried() && state.liveTranscript()) {
            <p class="status-note" role="status">Đã nhận: “{{ state.liveTranscript() }}”</p>
          }
        </div>
      }

      @if (deviceId()) {
        <div class="settings-card">
          <form class="voice-form" (submit)="$event.preventDefault(); saveVoice()">
            <nexa-settings-row
              title="Bật phản hồi giọng nói (Qwen TTS)"
              [description]="configured() ? 'Đọc phản hồi bằng giọng tiếng Việt qua loa Windows Agent.' : 'Máy chủ chưa cấu hình khóa dịch vụ giọng nói hợp lệ.'"
              [badge]="savedVoiceEnabled() ? 'Đang bật' : 'Đang tắt'"
              [badgeTone]="savedVoiceEnabled() ? 'success' : ''">
              <nexa-switch
                ariaLabel="Bật phản hồi giọng nói"
                [checked]="voice.enabled"
                (checkedChange)="voice.enabled = $event" />
            </nexa-settings-row>

            <nexa-settings-row
              title="Tự động phát sau mỗi phản hồi mới"
              description="Không tự phát lại lịch sử cũ khi khởi động lại hoặc kết nối lại.">
              <nexa-switch
                ariaLabel="Tự động phát sau mỗi phản hồi mới"
                [checked]="voice.automatic"
                (checkedChange)="voice.automatic = $event" />
            </nexa-settings-row>

            <div class="voice-selects">
              <label class="field">
                <span>Nội dung đọc</span>
                <select class="nx-select" name="content" [(ngModel)]="voice.includeChat">
                  <option [ngValue]="false">Chỉ kết quả công cụ</option>
                  <option [ngValue]="true">Công cụ và hội thoại AI</option>
                </select>
              </label>

              <label class="field">
                <span>Giọng đọc từ máy chủ</span>
                <select class="nx-select" name="voice" [(ngModel)]="voice.voice">
                  @for (v of voices(); track v.id) {
                    <option [value]="v.id">{{ v.name }}</option>
                  } @empty {
                    <option value="longanhuan_v3.1">Chưa nạp danh sách giọng đọc</option>
                  }
                </select>
              </label>

              <label class="field">
                <span>Tốc độ (0.5 – 2.0)</span>
                <input class="nx-input" name="speed" type="number" min="0.5" max="2" step="0.1" [(ngModel)]="voice.speed" />
              </label>

              <label class="field">
                <span>Âm lượng (%)</span>
                <input class="nx-input" name="volume" type="number" min="0" max="100" [(ngModel)]="voice.volume" />
              </label>
            </div>

            <div class="row-actions">
              <button class="nx-btn sm" type="submit" [disabled]="voiceBusy()">
                {{ voiceBusy() ? 'Đang lưu…' : 'Lưu cấu hình giọng nói' }}
              </button>
              <button
                class="nx-btn secondary sm"
                type="button"
                [disabled]="!savedVoiceEnabled() || voiceBusy() || !online()"
                (click)="testVoice()">
                Phát thử giọng đã lưu
              </button>
            </div>
          </form>

          <jarvis-voice-controls [device]="deviceId()" />

          <p class="muted-note">
            Hôm nay: <strong>{{ usage().calls }}</strong> lượt đọc · {{ usage().characters }} ký tự (giới hạn 6 lượt/phút, 60 lượt/ngày).
          </p>
        </div>
      } @else {
        <div class="settings-card empty-callout">
          <span>Hãy ghép nối ít nhất một Windows Agent để cấu hình và phát thử giọng nói.</span>
          <a routerLink="/settings/thiet-bi" class="nx-btn secondary sm">Đi tới Thiết bị và ứng dụng</a>
        </div>
      }
    </section>
  `,
  styles: `
    .section-stack {
      display: grid;
      gap: var(--nx-space-4);
    }

    .settings-card {
      padding: var(--nx-space-4);
      border-radius: var(--nx-radius-lg);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-raised);
      display: grid;
      gap: var(--nx-space-3);
    }

    .status-note,
    .muted-note {
      margin: 0;
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .status-note.warn {
      color: var(--nx-warn);
    }

    .card-title {
      margin: 0;
      font-size: var(--nx-text-sm);
      font-weight: 600;
      color: var(--nx-text);
    }

    .checklist {
      list-style: none;
      margin: 0;
      padding: 0;
      display: grid;
      gap: var(--nx-space-2);
    }

    .checklist li {
      display: flex;
      gap: var(--nx-space-2);
      align-items: flex-start;
      font-size: var(--nx-text-sm);
    }

    .checklist .dot {
      flex: none;
      width: 10px;
      height: 10px;
      margin-top: 5px;
      border-radius: 50%;
      background: var(--nx-muted);
    }

    .checklist li[data-tone='ok'] .dot {
      background: var(--nx-ok);
    }

    .checklist li[data-tone='warn'] .dot {
      background: var(--nx-warn);
    }

    .checklist li[data-tone='bad'] .dot {
      background: var(--nx-danger);
    }

    .item-text {
      display: grid;
      gap: 2px;
    }

    .hint {
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .voice-form {
      display: grid;
      gap: var(--nx-space-3);
    }

    .voice-selects {
      padding: var(--nx-space-2) 0;
      border-bottom: 1px solid var(--nx-border-subtle);
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(175px, 1fr));
      gap: var(--nx-space-3);
    }

    .field {
      display: grid;
      gap: var(--nx-space-1);
    }

    .field span {
      font-size: var(--nx-text-xs);
      font-weight: 500;
      color: var(--nx-text);
    }

    .row-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
    }

    .empty-callout {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: var(--nx-space-3);
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }

    .banner {
      margin: 0;
      padding: var(--nx-space-2) var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      font-size: var(--nx-text-sm);
    }

    .banner.ok {
      background: var(--nx-ok-subtle);
      color: var(--nx-ok);
    }

    .banner.err {
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
    }

    @media (forced-colors: active) {
      .settings-card {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class SettingsVoiceSection {
  private readonly speech = inject(SpeechService);
  private readonly destroy = inject(DestroyRef);
  readonly feed = inject(WorkspaceState).feed;
  readonly state = inject(WorkspaceState);
  readonly voiceSession = inject(VoiceSessionService);

  readonly deviceId = this.state.selectedDeviceId;
  readonly online = this.state.deviceOnline;
  readonly voiceBusy = signal(false);
  readonly notice = signal('');
  readonly error = signal('');
  readonly configured = signal(false);
  readonly voices = signal<{ id: string; name: string }[]>([]);
  readonly savedVoiceEnabled = signal(false);
  readonly usage = signal({ calls: 0, characters: 0, inputTokens: 0, outputTokens: 0 });

  voice: VoiceSettings = {
    enabled: false,
    automatic: true,
    includeChat: false,
    voice: 'longanhuan_v3.1',
    speed: 1,
    volume: 70,
  };

  readonly tried = signal(false);
  readonly checklist = computed(() =>
    buildVoiceChecklist(this.voiceSession.status(), {
      agentOnline: this.online(),
      isDesktopShell: this.state.isDesktopShell(),
    }),
  );
  readonly vosk = computed(() => voskBadge(this.voiceSession.status()));
  readonly listeningWarning = computed(() =>
    alwaysListeningWarning(this.voiceSession.enabled(), this.state.isDesktopShell()),
  );

  tryRecognition(): void {
    this.tried.set(true);
    this.state.liveTranscript.set('');
    this.voiceSession.start();
    setTimeout(() => this.voiceSession.refreshStatus(), 1500);
  }

  constructor() {
    // Refresh the diagnostics every 3 s while this section is open and the tab is visible.
    effect((cleanup) => {
      if (!this.deviceId()) return;
      const tick = () => {
        if (typeof document === 'undefined' || document.visibilityState === 'visible') this.voiceSession.refreshStatus();
      };
      tick();
      const timer = setInterval(tick, 3000);
      cleanup(() => clearInterval(timer));
    });

    this.speech
      .catalog()
      .pipe(takeUntilDestroyed())
      .subscribe({
        next: (c) => {
          this.configured.set(c.configured);
          this.voices.set(c.voices);
        },
        error: () => {},
      });

    effect((cleanup) => {
      const id = this.deviceId();
      if (!id) return;
      const sub = this.speech.settings(id).subscribe({
        next: (s) => {
          this.voice = { ...s };
          this.savedVoiceEnabled.set(s.enabled);
        },
        error: (e) => this.error.set(requestError(e, 'Không tải được cấu hình giọng nói.')),
      });
      cleanup(() => sub.unsubscribe());
    });

    effect((cleanup) => {
      const id = this.deviceId();
      this.feed.speechChange();
      if (!id) return;
      const sub = this.speech.usage(id).subscribe({
        next: (u) => this.usage.set(u),
        error: () => {},
      });
      cleanup(() => sub.unsubscribe());
    });
  }

  saveVoice(): void {
    if (this.voiceBusy()) return;
    if (
      this.voice.enabled &&
      !window.confirm(
        'Cho phép gửi phản hồi mới tới Alibaba Cloud TTS và phát qua loa Windows Agent?',
      )
    ) {
      return;
    }
    this.voiceBusy.set(true);
    this.error.set('');
    this.speech
      .configure(this.deviceId(), this.voice)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.voiceBusy.set(false)),
      )
      .subscribe({
        next: (s) => {
          this.voice = { ...s };
          this.savedVoiceEnabled.set(s.enabled);
          this.state.updateVoiceSettings(s);
          this.notice.set('Đã lưu cấu hình giọng nói.');
        },
        error: (e) => this.error.set(requestError(e, 'Không cập nhật được cấu hình giọng nói.')),
      });
  }

  testVoice(): void {
    this.error.set('');
    this.speech
      .test(this.deviceId())
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: () => this.notice.set('Đã gửi yêu cầu phát thử giọng nói.'),
        error: (e) => this.error.set(requestError(e, 'Không thể phát thử giọng nói.')),
      });
  }
}
