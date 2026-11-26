import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize } from 'rxjs';

import { requestError } from '../../core/services/auth-service';
import { ChatModel, ChatService } from '../../core/services/chat-service';
import { GeminiConfig, GeminiService, GeminiView } from '../../core/services/gemini-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { NexaSettingsRowComponent } from '../../shared/ui/nexa-settings-row';

@Component({
  selector: 'jarvis-gemini-settings',
  imports: [DatePipe, NexaSettingsRowComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="gemini-section" aria-label="Google Gemini">
      <div class="sec-head">
        <div>
          <h3>Google Gemini · Free Tier</h3>
          <p class="sec-sub">
            Cấu hình độc lập mô hình hội thoại và mô hình lập kế hoạch ngữ nghĩa. Đồng ý gửi Qwen không bao gồm Gemini.
          </p>
        </div>
        <button class="nx-btn secondary sm" type="button" [disabled]="busy()" (click)="load()">
          Làm mới trạng thái
        </button>
      </div>

      @if (error()) {
        <p class="err-box" role="alert">{{ error() }}</p>
      }

      @if (view(); as v) {
        <div class="meta-strip">
          <span>Credential Server: <strong>{{ v.credentialConfigured ? 'Đã cấu hình' : 'Chưa cấu hình' }}</strong></span>
          <span>Project: <strong>{{ v.projectRef }}</strong></span>
          <span>Model gần nhất: <strong>{{ v.currentModel || 'Chưa gọi' }}</strong></span>
          <span>Reset kế tiếp: <strong>{{ v.nextPacificReset | date:'HH:mm dd/MM':'+0700' }} VN</strong> ({{ pacific(v.nextPacificReset) }})</span>
        </div>
      }

      @if (config(); as c) {
        <div class="rows-stack">
          <nexa-settings-row
            title="Bật Google Gemini"
            description="Chỉ dùng project Free Tier chưa liên kết Billing; tắt Gemini nếu thay đổi tier."
            [badge]="c.enabled ? 'Đang bật' : 'Đang tắt'"
            [badgeTone]="c.enabled ? 'success' : ''">
            <input
              type="checkbox"
              aria-label="Bật Gemini"
              [checked]="c.enabled"
              (change)="set('enabled', $any($event.target).checked)" />
          </nexa-settings-row>

          <label class="confirm-row">
            <input
              type="checkbox"
              [checked]="c.freeTierConfirmed"
              (change)="set('freeTierConfirmed', $any($event.target).checked)" />
            <span>
              Tôi xác nhận project này ở Free Tier, chưa liên kết Billing và sẽ tắt Gemini nếu thay đổi tier.
            </span>
          </label>

          <nexa-settings-row
            title="Provider Chat mặc định"
            description="Chọn nhà cung cấp mặc định khi khởi tạo cuộc trò chuyện mới.">
            <select
              class="nx-select compact-select"
              aria-label="Provider Chat mặc định"
              [value]="c.chatProvider"
              (change)="set('chatProvider', $any($event.target).value)">
              <option value="qwen">Qwen</option>
              <option value="gemini">Gemini</option>
            </select>
          </nexa-settings-row>

          <nexa-settings-row
            title="Mô hình hội thoại chính (Model Chat)"
            description="Lấy động từ cấu hình model Gemini đã cấp phép trên backend.">
            <select
              class="nx-select compact-select"
              aria-label="Model Chat"
              [value]="c.chatModel"
              (change)="set('chatModel', $any($event.target).value)">
              @for (id of c.modelOrder; track id) {
                <option [value]="id">{{ id }}</option>
              }
            </select>
          </nexa-settings-row>

          <nexa-settings-row
            title="Mô hình lập kế hoạch ngữ nghĩa (Model Semantic Planner)"
            description="Thực thi kế hoạch công cụ Windows có xác minh từ Tool Registry.">
            <select
              class="nx-select compact-select"
              aria-label="Model Semantic Planner"
              [value]="c.plannerModel"
              (change)="set('plannerModel', $any($event.target).value)">
              @for (id of c.modelOrder; track id) {
                <option [value]="id">{{ id }}</option>
              }
            </select>
          </nexa-settings-row>

          <nexa-settings-row
            title="Dự phòng hạn ngạch ngày (Daily Quota Fallback)"
            description="Tự chuyển sang model Gemini đủ điều kiện tiếp theo khi có bằng chứng hết quota ngày.">
            <input
              type="checkbox"
              aria-label="Tự chuyển model khi có bằng chứng hết quota ngày"
              [checked]="c.autoFallback"
              (change)="set('autoFallback', $any($event.target).checked)" />
          </nexa-settings-row>

          <nexa-settings-row
            title="Dự phòng tính khả dụng tạm thời (Temporary Availability Fallback)"
            description="Cho phép chuyển tạm trong cùng danh sách model Gemini đủ điều kiện khi giới hạn ngắn hạn vượt quá thời gian chờ; không tự chuyển sang Qwen khi timeout.">
            <input
              type="checkbox"
              aria-label="Cho phép chuyển tạm khi giới hạn ngắn hạn không thể chờ trong thời hạn"
              [checked]="c.temporaryFallback"
              (change)="set('temporaryFallback', $any($event.target).checked)" />
          </nexa-settings-row>
        </div>

        <div class="order-panel nx-glass-subtle">
          <div class="order-head">
            <span>Thứ tự ưu tiên &amp; Ước tính hạn mức Gemini</span>
            <span class="order-note">Số liệu ước tính cục bộ, không phải đồng hồ chính thức từ Google</span>
          </div>

          <ol class="model-list">
            @for (id of c.modelOrder; track id; let i = $index) {
              <li class="model-item">
                <div class="model-left">
                  <label class="model-check">
                    <input
                      type="checkbox"
                      [checked]="c.enabledModels.includes(id)"
                      (change)="toggle(id, $any($event.target).checked)" />
                    <span>{{ id }}</span>
                  </label>
                  @for (m of view()?.models || []; track m.model) {
                    @if (m.model === id) {
                      <span class="model-quota">
                        Ước tính còn {{ m.estimatedRemaining }}/{{ m.estimatedRpd }} req/ngày · RPM {{ m.estimatedRpm }} · TPM {{ m.estimatedTpm }}
                      </span>
                      @if (m.confirmedUnavailable) {
                        <span class="model-warn" role="status">
                          {{ m.confirmedUnavailable }} · tới {{ m.nextReset | date:'HH:mm dd/MM':'+0700' }}
                        </span>
                      }
                      @if (m.lastError) {
                        <span class="model-warn">Lỗi gần nhất: {{ m.lastError }}</span>
                      }
                    }
                  }
                </div>

                <div class="model-arrows">
                  <button
                    class="nx-btn secondary sm"
                    type="button"
                    (click)="move(i, -1)"
                    [disabled]="i === 0"
                    [attr.aria-label]="'Ưu tiên cao hơn ' + id">
                    ↑
                  </button>
                  <button
                    class="nx-btn secondary sm"
                    type="button"
                    (click)="move(i, 1)"
                    [disabled]="i === c.modelOrder.length - 1"
                    [attr.aria-label]="'Ưu tiên thấp hơn ' + id">
                    ↓
                  </button>
                </div>
              </li>
            }
          </ol>
        </div>

        <div class="save-bar">
          @if (savedNotice()) {
            <span class="saved-msg" role="status">{{ savedNotice() }}</span>
          }
          <button class="nx-btn sm" type="button" [disabled]="busy()" (click)="save()">
            {{ busy() ? 'Đang lưu…' : 'Lưu cấu hình AI' }}
          </button>
        </div>
      }
    </section>
  `,
  styles: `
    .gemini-section {
      display: grid;
      gap: 0.9rem;
    }

    .sec-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: 0.75rem;
      flex-wrap: wrap;
    }

    h3 {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: 0.95rem;
      font-weight: 600;
      color: var(--nx-text);
    }

    .sec-sub {
      margin: 0.22rem 0 0;
      font-size: 0.75rem;
      color: var(--nx-text-muted);
    }

    .meta-strip {
      padding: 0.65rem 0.1rem;
      border-top: 1px solid var(--nx-border-faint);
      border-bottom: 1px solid var(--nx-border-faint);
      display: flex;
      flex-wrap: wrap;
      gap: 0.45rem 1.25rem;
      font-size: 0.73rem;
      color: var(--nx-text-secondary);
    }

    .meta-strip strong {
      color: var(--nx-text);
      font-weight: 550;
    }

    .rows-stack {
      display: grid;
      gap: 0;
    }

    .confirm-row {
      display: flex;
      align-items: flex-start;
      gap: 0.65rem;
      padding: 0.78rem 0.1rem;
      border-bottom: 1px solid var(--nx-border-faint);
      font-size: 0.77rem;
      line-height: 1.5;
      color: var(--nx-text-secondary);
      cursor: pointer;
    }

    .compact-select {
      min-width: 210px;
      padding: 0.42rem 0.7rem;
      font-size: 0.78rem;
    }

    .order-panel {
      padding: 0.9rem 1rem;
      border-radius: 0.875rem;
      background: rgba(255, 255, 255, 0.025);
      border: 1px solid var(--nx-border-faint);
      display: grid;
      gap: 0.65rem;
    }

    .order-head {
      display: flex;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 0.5rem;
      font-size: 0.78rem;
      font-weight: 550;
      color: var(--nx-text);
    }

    .order-note {
      font-size: 0.7rem;
      font-weight: 400;
      color: var(--nx-text-muted);
    }

    .model-list {
      list-style: none;
      margin: 0;
      padding: 0;
      display: grid;
      gap: 0.5rem;
    }

    .model-item {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
      padding-top: 0.5rem;
      border-top: 1px solid var(--nx-border-faint);
    }

    .model-left {
      display: grid;
      gap: 0.16rem;
    }

    .model-check {
      display: inline-flex;
      align-items: center;
      gap: 0.45rem;
      font-size: 0.78rem;
      font-weight: 520;
      color: var(--nx-text);
      cursor: pointer;
    }

    .model-quota {
      font-family: var(--nx-font-mono);
      font-size: 0.69rem;
      color: var(--nx-text-muted);
    }

    .model-warn {
      font-size: 0.69rem;
      color: var(--nx-warning);
    }

    .model-arrows {
      display: flex;
      gap: 0.3rem;
      flex-shrink: 0;
    }

    .save-bar {
      display: flex;
      justify-content: flex-end;
      align-items: center;
      gap: 0.75rem;
    }

    .saved-msg {
      font-size: 0.75rem;
      color: var(--nx-success);
    }

    .err-box {
      margin: 0;
      padding: 0.55rem 0.8rem;
      border-radius: 0.75rem;
      background: var(--nx-danger-soft);
      color: #fecaca;
      font-size: 0.76rem;
    }
  `,
})
export class GeminiSettings {
  private readonly api = inject(GeminiService);
  private readonly chat = inject(ChatService);
  private readonly state = inject(WorkspaceState);
  private readonly destroy = inject(DestroyRef);

  readonly view = signal<GeminiView | null>(null);
  readonly config = signal<GeminiConfig | null>(null);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly savedNotice = signal('');

  constructor() {
    this.load();
  }

  pacific(value: string): string {
    return new Intl.DateTimeFormat('vi-VN', {
      timeZone: 'America/Los_Angeles',
      dateStyle: 'short',
      timeStyle: 'medium',
    }).format(new Date(value));
  }

  load(): void {
    this.busy.set(true);
    this.api
      .get()
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (v) => {
          this.view.set(v);
          this.config.set(v.config);
          this.error.set('');
        },
        error: (e) => this.error.set(requestError(e, 'Không tải được cấu hình Gemini.')),
      });
  }

  set<K extends keyof GeminiConfig>(key: K, value: GeminiConfig[K]): void {
    this.savedNotice.set('');
    this.config.update((c) => (c ? { ...c, [key]: value } : c));
  }

  toggle(id: string, on: boolean): void {
    this.savedNotice.set('');
    const c = this.config();
    if (!c) return;
    this.set(
      'enabledModels',
      on ? [...new Set([...c.enabledModels, id])] : c.enabledModels.filter((x) => x !== id),
    );
  }

  move(i: number, delta: number): void {
    this.savedNotice.set('');
    const c = this.config();
    if (!c) return;
    const ids = [...c.modelOrder];
    [ids[i], ids[i + delta]] = [ids[i + delta], ids[i]];
    this.set('modelOrder', ids);
  }

  save(): void {
    const c = this.config();
    if (!c || this.busy()) return;
    this.busy.set(true);
    this.savedNotice.set('');
    this.api
      .save(c)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (v) => {
          this.view.set(v);
          this.error.set('');
          this.savedNotice.set('Đã lưu cấu hình AI.');
          this.chat
            .providers()
            .pipe(takeUntilDestroyed(this.destroy))
            .subscribe((r) => {
              this.state.providers.set(r.providers);
              this.state.applyDefaultModelFromSettings(r.defaultModel as ChatModel);
            });
        },
        error: (e) => this.error.set(requestError(e, 'Không lưu được cấu hình Gemini.')),
      });
  }
}
