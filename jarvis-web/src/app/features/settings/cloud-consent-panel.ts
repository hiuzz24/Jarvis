import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { providerDisplayName } from '../../core/models/ai-models';
import { CloudConsent, CloudConsentService } from '../../core/services/cloud-consent-service';
import { NexaSettingsRowComponent } from '../../shared/ui/nexa-settings-row';

@Component({
  selector: 'nexa-cloud-consent-panel',
  imports: [NexaSettingsRowComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="consent-panel" aria-label="Quyền gửi dữ liệu Cloud AI">
      <div class="consent-head">
        <div>
          <h3>Quyền gửi dữ liệu Cloud AI</h3>
          <p class="consent-sub">
            Áp dụng cho câu lệnh, ngữ cảnh cùng nhà cung cấp, thông tin công cụ và kết quả cần thiết. Không cấp quyền thực thi trên Windows.
          </p>
        </div>
      </div>

      <div class="consent-rows">
        @for (v of consent.values(); track v.provider) {
          <nexa-settings-row
            [title]="providerTitle(v.provider)"
            [description]="modeDescription(v.mode)"
            [badge]="modeLabel(v.mode)"
            [badgeTone]="modeTone(v.mode)">
            <select
              class="nx-select consent-select"
              [attr.aria-label]="'Quyền gửi dữ liệu ' + providerTitle(v.provider)"
              [value]="v.mode"
              [disabled]="busy()"
              (change)="save(v, $event)">
              <option value="ASK" [selected]="v.mode === 'ASK'">Hỏi mỗi lần</option>
              <option value="ALWAYS" [selected]="v.mode === 'ALWAYS'">Luôn cho phép</option>
              <option value="NEVER" [selected]="v.mode === 'NEVER'">Không cho phép</option>
            </select>
          </nexa-settings-row>
        } @empty {
          <p class="consent-empty">Đang tải cấu hình quyền Cloud AI…</p>
        }
      </div>

      @if (message()) {
        <p class="consent-msg" [class.is-err]="isError()" role="status">{{ message() }}</p>
      }
    </section>
  `,
  styles: `
    .consent-panel {
      display: grid;
      gap: var(--nx-space-3);
      padding: var(--nx-space-4);
      border-radius: var(--nx-radius-lg);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-raised);
    }

    .consent-head h3 {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-md);
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .consent-sub {
      margin: var(--nx-space-1) 0 0;
      font-size: var(--nx-text-sm);
      line-height: 1.5;
      color: var(--nx-muted);
    }

    .consent-rows {
      display: grid;
    }

    .consent-select {
      min-width: 176px;
      padding: 6px var(--nx-space-3);
      font-size: var(--nx-text-sm);
    }

    .consent-empty {
      margin: 0;
      padding: var(--nx-space-2) 0;
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }

    .consent-msg {
      margin: 0;
      padding: var(--nx-space-2) var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      background: var(--nx-ok-subtle);
      color: var(--nx-ok);
      font-size: var(--nx-text-sm);
    }

    .consent-msg.is-err {
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
    }

    @media (forced-colors: active) {
      .consent-panel {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class CloudConsentPanel {
  readonly consent = inject(CloudConsentService);
  readonly busy = signal(false);
  readonly message = signal('');
  readonly isError = signal(false);

  constructor() {
    this.consent.refresh();
  }

  providerTitle(provider: string): string {
    return providerDisplayName(provider);
  }

  modeLabel(mode: CloudConsent['mode']): string {
    if (mode === 'ALWAYS') return 'Luôn cho phép';
    if (mode === 'NEVER') return 'Không cho phép';
    return 'Hỏi mỗi lần';
  }

  modeTone(mode: CloudConsent['mode']): string {
    if (mode === 'ALWAYS') return 'violet';
    if (mode === 'NEVER') return 'danger';
    return 'info';
  }

  modeDescription(mode: CloudConsent['mode']): string {
    if (mode === 'ALWAYS') {
      return 'Gửi câu lệnh tới nhà cung cấp này mà không hiện thẻ hỏi lại theo từng lượt.';
    }
    if (mode === 'NEVER') {
      return 'Chặn gửi câu lệnh và ngữ cảnh tới nhà cung cấp này.';
    }
    return 'Hiện thẻ xác nhận phía trên ô soạn trước khi gửi dữ liệu lượt mới.';
  }

  save(value: CloudConsent, event: Event): void {
    const mode = (event.target as HTMLSelectElement).value as CloudConsent['mode'];
    this.busy.set(true);
    this.isError.set(false);
    this.consent.update(value, mode).subscribe({
      next: () => {
        this.busy.set(false);
        this.isError.set(false);
        this.message.set('Đã lưu quyền theo tài khoản Owner.');
        this.consent.refresh();
      },
      error: () => {
        this.busy.set(false);
        this.isError.set(true);
        this.message.set('Không lưu được quyền.');
        this.consent.refresh();
      },
    });
  }
}
