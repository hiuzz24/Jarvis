import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize } from 'rxjs';

import { requestError } from '../../core/services/auth-service';
import { ChatModel, ChatService } from '../../core/services/chat-service';
import { GeminiConfig, GeminiService, GeminiView } from '../../core/services/gemini-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { NexaSettingsRowComponent, NexaSwitchComponent } from '../../shared/ui/nexa-settings-row';

@Component({
  selector: 'jarvis-gemini-settings',
  imports: [DatePipe, NexaSettingsRowComponent, NexaSwitchComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="gemini-section" aria-label="Google Gemini">
      <div class="sec-head">
        <div>
          <h3>Google Gemini · Gói miễn phí</h3>
          <p class="sec-sub">
            Cấu hình độc lập mô hình hội thoại và mô hình lập kế hoạch tác vụ. Đồng ý gửi Qwen không bao gồm Gemini.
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
          <span>Khóa máy chủ: <strong>{{ v.credentialConfigured ? 'Đã cấu hình' : 'Chưa cấu hình' }}</strong></span>
          <span>Dự án: <strong>{{ v.projectRef }}</strong></span>
          <span>Mô hình gần nhất: <strong>{{ v.currentModel || 'Chưa gọi' }}</strong></span>
          <span>Làm mới hạn mức kế tiếp: <strong>{{ v.nextPacificReset | date:'HH:mm dd/MM':'+0700' }}</strong> ({{ pacific(v.nextPacificReset) }})</span>
        </div>
      }

      @if (config(); as c) {
        <div class="rows-stack">
          <nexa-settings-row
            title="Bật Google Gemini"
            description="Chỉ dùng dự án gói miễn phí chưa liên kết thanh toán; tắt Gemini nếu đổi gói."
            [badge]="c.enabled ? 'Đang bật' : 'Đang tắt'"
            [badgeTone]="c.enabled ? 'success' : ''">
            <nexa-switch
              ariaLabel="Bật Gemini"
              [checked]="c.enabled"
              (checkedChange)="set('enabled', $event)" />
          </nexa-settings-row>

          <label class="confirm-row">
            <input
              type="checkbox"
              [checked]="c.freeTierConfirmed"
              (change)="set('freeTierConfirmed', $any($event.target).checked)" />
            <span>
              Tôi xác nhận dự án này đang ở gói miễn phí, chưa liên kết thanh toán và sẽ tắt Gemini nếu thay đổi gói.
            </span>
          </label>

          <nexa-settings-row
            title="Nhà cung cấp hội thoại mặc định"
            description="Chọn nhà cung cấp mặc định khi bắt đầu cuộc trò chuyện mới.">
            <select
              class="nx-select compact-select"
              aria-label="Nhà cung cấp hội thoại mặc định"
              [value]="c.chatProvider"
              (change)="set('chatProvider', $any($event.target).value)">
              <option value="qwen">Qwen</option>
              <option value="gemini">Gemini</option>
            </select>
          </nexa-settings-row>

          <nexa-settings-row
            title="Mô hình hội thoại chính"
            description="Lấy động từ danh sách mô hình Gemini đã cấp phép trên máy chủ.">
            <select
              class="nx-select compact-select"
              aria-label="Mô hình hội thoại chính"
              [value]="c.chatModel"
              (change)="set('chatModel', $any($event.target).value)">
              @for (id of c.modelOrder; track id) {
                <option [value]="id">{{ id }}</option>
              }
            </select>
          </nexa-settings-row>

          <nexa-settings-row
            title="Mô hình lập kế hoạch tác vụ"
            description="Lập kế hoạch công cụ Windows có xác minh từ danh mục công cụ của thiết bị.">
            <select
              class="nx-select compact-select"
              aria-label="Mô hình lập kế hoạch tác vụ"
              [value]="c.plannerModel"
              (change)="set('plannerModel', $any($event.target).value)">
              @for (id of c.modelOrder; track id) {
                <option [value]="id">{{ id }}</option>
              }
            </select>
          </nexa-settings-row>

          <nexa-settings-row
            title="Dự phòng khi hết hạn mức ngày"
            description="Tự chuyển sang mô hình Gemini đủ điều kiện tiếp theo khi có bằng chứng hết hạn mức ngày.">
            <nexa-switch
              ariaLabel="Tự chuyển mô hình khi hết hạn mức ngày"
              [checked]="c.autoFallback"
              (checkedChange)="set('autoFallback', $event)" />
          </nexa-settings-row>

          <nexa-settings-row
            title="Dự phòng khi giới hạn tạm thời"
            description="Cho phép chuyển tạm trong cùng danh sách mô hình Gemini đủ điều kiện khi giới hạn ngắn hạn vượt quá thời gian chờ; không tự chuyển sang Qwen khi quá giờ.">
            <nexa-switch
              ariaLabel="Cho phép chuyển tạm khi giới hạn ngắn hạn"
              [checked]="c.temporaryFallback"
              (checkedChange)="set('temporaryFallback', $event)" />
          </nexa-settings-row>
        </div>

        <div class="order-panel">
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
                        Ước tính còn {{ m.estimatedRemaining }}/{{ m.estimatedRpd }} lượt/ngày · {{ m.estimatedRpm }} lượt/phút · {{ m.estimatedTpm }} token/phút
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
      gap: var(--nx-space-3);
      padding: var(--nx-space-4);
      border-radius: var(--nx-radius-lg);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-raised);
    }

    .sec-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: var(--nx-space-3);
      flex-wrap: wrap;
    }

    h3 {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-md);
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .sec-sub {
      margin: var(--nx-space-1) 0 0;
      font-size: var(--nx-text-sm);
      line-height: 1.5;
      color: var(--nx-muted);
    }

    .meta-strip {
      padding: var(--nx-space-2) 0;
      border-top: 1px solid var(--nx-border-subtle);
      border-bottom: 1px solid var(--nx-border-subtle);
      display: flex;
      flex-wrap: wrap;
      gap: var(--nx-space-2) var(--nx-space-4);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .meta-strip strong {
      color: var(--nx-text-strong);
      font-weight: 600;
    }

    .rows-stack {
      display: grid;
      gap: 0;
    }

    .confirm-row {
      display: flex;
      align-items: flex-start;
      gap: var(--nx-space-2);
      padding: var(--nx-space-3) 0;
      border-bottom: 1px solid var(--nx-border-subtle);
      font-size: var(--nx-text-sm);
      line-height: 1.5;
      color: var(--nx-text);
      cursor: pointer;
    }

    .compact-select {
      min-width: 196px;
      padding: 6px var(--nx-space-3);
      font-size: var(--nx-text-sm);
    }

    .order-panel {
      padding: var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      background: var(--nx-bg-subtle);
      border: 1px solid var(--nx-border-subtle);
      display: grid;
      gap: var(--nx-space-2);
    }

    .order-head {
      display: flex;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
      font-size: var(--nx-text-sm);
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .order-note {
      font-size: var(--nx-text-xs);
      font-weight: 400;
      color: var(--nx-muted);
    }

    .model-list {
      list-style: none;
      margin: 0;
      padding: 0;
      display: grid;
      gap: var(--nx-space-2);
    }

    .model-item {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--nx-space-3);
      padding-top: var(--nx-space-2);
      border-top: 1px solid var(--nx-border-subtle);
    }

    .model-left {
      display: grid;
      gap: 2px;
    }

    .model-check {
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-2);
      font-size: var(--nx-text-sm);
      font-weight: 500;
      color: var(--nx-text-strong);
      cursor: pointer;
    }

    .model-quota {
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .model-warn {
      font-size: var(--nx-text-xs);
      color: var(--nx-warn);
    }

    .model-arrows {
      display: flex;
      gap: var(--nx-space-1);
      flex-shrink: 0;
    }

    .save-bar {
      display: flex;
      justify-content: flex-end;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--nx-space-3);
    }

    .saved-msg {
      font-size: var(--nx-text-sm);
      color: var(--nx-ok);
    }

    .err-box {
      margin: 0;
      padding: var(--nx-space-2) var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
      font-size: var(--nx-text-sm);
    }

    @media (forced-colors: active) {
      .gemini-section,
      .order-panel {
        border: 1px solid CanvasText;
      }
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

  pacific(value: string | null | undefined): string {
    if (!value) return '—';
    const ms = Date.parse(value);
    if (Number.isNaN(ms)) return '—';
    return new Intl.DateTimeFormat('vi-VN', {
      timeZone: 'America/Los_Angeles',
      dateStyle: 'short',
      timeStyle: 'medium',
    }).format(new Date(ms));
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
