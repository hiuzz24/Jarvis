import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, signal } from '@angular/core';
import {
  alwaysListeningWarning,
  buildVoiceChecklist,
  groqReadiness,
} from '../../../core/settings/voice-status-model';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { SpeechService } from '../../../core/services/speech-service';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';

import { requestError } from '../../../core/services/auth-service';
import { VoiceSessionService } from '../../../core/services/voice-session-service';
import { WorkspaceState } from '../../../core/services/workspace-state';
import { NexaSettingsRowComponent, NexaSwitchComponent } from '../../../shared/ui/nexa-settings-row';

@Component({
  selector: 'nexa-settings-voice',
  imports: [FormsModule, NexaSettingsRowComponent, NexaSwitchComponent, RouterLink],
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
          description="Windows Agent nghe từ khóa tại máy. Chỉ thu câu lệnh khi đã cấp riêng quyền Groq Whisper."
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



        @if (deviceId()) {
          <nexa-settings-row title="Cho phép gửi âm thanh tới Groq Whisper"
            description="Sau khi bấm micro hoặc gọi Nexa, âm thanh câu lệnh được gửi tới Groq Whisper Large V3 để nhận dạng tiếng Việt và tên ứng dụng. Cần Internet. Chỉ bật trên tài khoản Free Plan."
            [badge]="voiceSession.groqAsr() ? 'Đang bật' : 'Đang tắt'">
            <nexa-switch ariaLabel="Cho phép gửi âm thanh tới Groq Whisper" [checked]="voiceSession.groqAsr()"
              [disabled]="voiceSession.cloudAsrSaving()" (checkedChange)="voiceSession.configureGroqAsr($event)" />
          </nexa-settings-row>
        }
        @if (deviceId() && state.voiceSettings(); as prefs) {
          <nexa-settings-row title="Đọc câu trả lời bằng tiếng Việt"
            [description]="state.speechConfigured() ? 'Đọc tại máy sau yêu cầu bằng giọng nói. Không gửi văn bản tới dịch vụ đọc bên ngoài.' : 'Thiếu bộ giọng Việt VAIS1000 trên Server.'">
            <nexa-switch ariaLabel="Đọc câu trả lời bằng tiếng Việt"
              [checked]="prefs.enabled && prefs.automatic"
              [disabled]="!state.speechConfigured() || savingVoice()"
              (checkedChange)="setLocalVoice($event)" />
          </nexa-settings-row>
        }
        @if (listeningWarning()) {
          <p class="status-note warn" role="status">{{ listeningWarning() }}</p>
        }

        @if (deviceId()) {
          <p class="status-note" [class.warn]="voiceSession.status()?.groqBlocker" role="status">{{ groq() }}</p>
        }

        @if (voiceSession.notice()) {
          <p class="status-note" role="status">{{ voiceSession.notice() }}</p>
        }
      </div>

      @if (deviceId()) {
        <div class="settings-card" aria-label="Tình trạng nhận diện giọng nói">
          <h3 class="card-title">Tình trạng nhận diện giọng nói</h3>
          <p class="status-note">Trên Windows, nhấp phải biểu tượng micro NEXA ở khay hệ thống rồi chọn
            “Thiết lập micro…” để đổi đầu vào hoặc xem mức âm khi nói. Tắt nghe từ khóa trước khi đổi micro.</p>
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
          <p class="status-note">Nếu đã cho phép tự gửi, câu lệnh nhận dạng được sẽ chuyển tới AI.</p>
          <div class="row-actions">
            <button class="nx-btn secondary sm" type="button" (click)="tryRecognition()">Nói câu lệnh</button>
          </div>
          @if (state.listeningActive()) {
            <p class="status-note" role="status">Đang nghe… {{ state.liveTranscript() }}</p>
          } @else if (tried() && state.liveTranscript()) {
            <p class="status-note" role="status">Đã nhận: “{{ state.liveTranscript() }}”</p>
          }
        </div>
      }

      @if (!deviceId()) {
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
  readonly state = inject(WorkspaceState);
  readonly voiceSession = inject(VoiceSessionService);
  readonly deviceId = this.state.selectedDeviceId;
  readonly online = this.state.deviceOnline;
  readonly notice = signal('');
  readonly error = signal('');
  readonly tried = signal(false);
  readonly checklist = computed(() => buildVoiceChecklist(this.voiceSession.status(), {agentOnline: this.online(), isDesktopShell: this.state.isDesktopShell()}));
  readonly groq = computed(() => groqReadiness(this.voiceSession.status()));
  readonly listeningWarning = computed(() => alwaysListeningWarning(this.voiceSession.enabled(), this.state.isDesktopShell()));
  private readonly speech = inject(SpeechService);
  private readonly destroy = inject(DestroyRef);
  readonly savingVoice = signal(false);

  setLocalVoice(enabled: boolean): void {
    const device = this.deviceId(), current = this.state.voiceSettings();
    if (!device || !current || this.savingVoice()) return;
    this.savingVoice.set(true);
    this.error.set('');
    this.speech.configure(device, {...current, enabled, automatic: enabled, voice: 'vais1000'})
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.savingVoice.set(false)))
      .subscribe({
        next: v => { if (device === this.deviceId()) this.state.updateVoiceSettings(v); },
        error: () => this.error.set('Không lưu được tùy chọn đọc câu trả lời.'),
      });
  }

  tryRecognition(): void {
    this.tried.set(true); this.state.liveTranscript.set(''); this.voiceSession.start();
  }
  constructor() {
    effect((cleanup) => {
      if (!this.deviceId()) return;
      const tick = () => { if (typeof document === 'undefined' || document.visibilityState === 'visible') this.voiceSession.refreshStatus(); };
      tick(); const timer=setInterval(tick,3000); cleanup(() => clearInterval(timer));
    });
  }
}
