import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { Provider } from '../../core/services/chat-service';
import { JarvisIcon } from '../../shared/icon';

@Component({
  selector: 'nexa-consent-dialog',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (open()) {
      <div class="consent-backdrop" role="presentation" (click)="cancel.emit()">
        <section
          class="consent-card nx-glass"
          role="dialog"
          aria-modal="true"
          aria-labelledby="consent-title"
          (click)="$event.stopPropagation()">
          <header class="consent-head">
            <div class="consent-icon" aria-hidden="true">
              <jarvis-icon name="lock" [size]="16" />
            </div>
            <div>
              <h3 id="consent-title">Quyền gửi dữ liệu Cloud AI</h3>
              <p class="consent-sub">Minh bạch quyền riêng tư · Xác nhận theo từng lượt</p>
            </div>
          </header>

          <p class="consent-copy">
            @if (provider() === 'gemini') {
              NEXA cần gửi câu lệnh này, ngữ cảnh đã đồng ý cho cùng provider và kết quả công cụ cần thiết tới
              <strong>Google Gemini API</strong>. Google có thể dùng dữ liệu Free Tier để cải thiện sản phẩm.
            } @else {
              NEXA cần gửi câu lệnh này, ngữ cảnh đã đồng ý cho cùng provider và kết quả công cụ cần thiết tới
              <strong>Alibaba Cloud (Qwen)</strong> để xử lý phản hồi.
            }
          </p>

          <p class="consent-note">
            Chế độ “Luôn cho phép”, “Hỏi mỗi lần” và “Không cho phép” được lưu theo Owner trong Settings → Cloud Consent.
          </p>

          <div class="consent-actions">
            <button
              type="button"
              class="j-btn ghost sm"
              (click)="cancel.emit()"
              [disabled]="busy()">
              Hủy
            </button>
            <button
              type="button"
              class="j-btn sm"
              (click)="confirm.emit()"
              [disabled]="busy()">
              Đồng ý &amp; gửi tới {{ provider() === 'gemini' ? 'Gemini' : 'Qwen' }}
            </button>
          </div>
        </section>
      </div>
    }
  `,
  styles: `
    .consent-backdrop {
      position: fixed;
      inset: 0;
      z-index: 60;
      display: grid;
      place-items: center;
      padding: 1rem;
      background: rgba(4, 5, 9, 0.78);
      backdrop-filter: blur(12px);
    }

    .consent-card {
      width: min(440px, 100%);
      padding: 1.5rem;
      border-radius: 1.5rem;
      border: 1px solid var(--nx-border-active);
      background: var(--nx-glass);
      box-shadow: var(--nx-shadow-ambient);
      display: grid;
      gap: 0.95rem;
    }

    .consent-head {
      display: flex;
      align-items: center;
      gap: 0.75rem;
    }

    .consent-icon {
      width: 34px;
      height: 34px;
      border-radius: 9999px;
      background: rgba(169, 154, 245, 0.16);
      color: var(--nx-lavender);
      display: grid;
      place-items: center;
      flex-shrink: 0;
    }

    h3 {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: 0.92rem;
      font-weight: 600;
      color: var(--nx-text);
    }

    .consent-sub {
      margin: 0.15rem 0 0;
      font-size: 0.72rem;
      color: var(--nx-text-muted);
    }

    .consent-copy {
      margin: 0;
      font-size: 0.8125rem;
      line-height: 1.6;
      color: var(--nx-text-soft);
    }

    .consent-note {
      margin: 0;
      padding: 0.55rem 0.75rem;
      border-radius: 0.75rem;
      background: rgba(255, 255, 255, 0.035);
      border: 1px solid var(--nx-border-faint);
      font-size: 0.72rem;
      line-height: 1.45;
      color: var(--nx-text-muted);
    }

    .consent-actions {
      display: flex;
      align-items: center;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: 0.5rem;
      padding-top: 0.25rem;
    }
  `,
})
export class NexaConsentDialogComponent {
  readonly open = input(false);
  readonly provider = input<Provider>('qwen');
  readonly busy = input(false);

  readonly cancel = output<void>();
  readonly confirm = output<void>();
}
