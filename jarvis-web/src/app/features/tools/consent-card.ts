import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { Provider } from '../../core/services/chat-service';
import { JarvisIcon } from '../../shared/icon';

@Component({
  selector: 'nexa-consent-card',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section
      class="consent-dock"
      role="region"
      aria-label="Xác nhận gửi dữ liệu Cloud AI"
      [hidden]="!open()"
      (keydown.escape)="onEscape()">
      <header class="consent-head">
        <div class="head-left">
          <span class="consent-icon" aria-hidden="true">
            <jarvis-icon name="lock" [size]="15" />
          </span>
          <span class="consent-title">Xác nhận gửi dữ liệu Cloud AI</span>
        </div>
        <span class="j-badge violet">
          {{ provider() === 'gemini' ? 'Google Gemini' : 'Alibaba Cloud · Qwen' }}
        </span>
      </header>

      @if (previewText(); as preview) {
        <p class="consent-preview">“{{ preview }}”</p>
      }

      <p class="consent-copy">
        @if (provider() === 'gemini') {
          NEXA cần gửi câu lệnh này, ngữ cảnh cùng nhà cung cấp và kết quả công cụ cần thiết tới
          <strong>Google Gemini API</strong>. Chế độ hỏi được lưu tại <strong>Cài đặt → AI và mô hình</strong>.
        } @else {
          NEXA cần gửi câu lệnh này, ngữ cảnh cùng nhà cung cấp và kết quả công cụ cần thiết tới
          <strong>Alibaba Cloud (Qwen)</strong>. Chế độ hỏi được lưu tại <strong>Cài đặt → AI và mô hình</strong>.
        }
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
          {{ busy() ? 'Đang gửi…' : ('Đồng ý & gửi tới ' + (provider() === 'gemini' ? 'Gemini' : 'Qwen')) }}
        </button>
      </div>
    </section>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }

    .consent-dock[hidden] {
      display: none;
    }

    .consent-dock {
      display: grid;
      gap: var(--nx-space-2);
      padding: var(--nx-space-3);
      border-radius: var(--nx-radius-lg);
      border: 1px solid var(--nx-border-active);
      background: var(--nx-bg-elevated);
      box-shadow: var(--nx-shadow-ambient);
      text-align: left;
    }

    .consent-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
    }

    .head-left {
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
    }

    .consent-icon {
      width: 26px;
      height: 26px;
      border-radius: var(--nx-radius-md);
      background: var(--nx-accent-subtle);
      color: var(--nx-accent);
      display: inline-grid;
      place-items: center;
      flex-shrink: 0;
    }

    .consent-title {
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-sm);
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .consent-preview {
      margin: 0;
      padding: var(--nx-space-2);
      border-radius: var(--nx-radius-md);
      background: var(--nx-bg-subtle);
      border: 1px solid var(--nx-border-subtle);
      font-size: var(--nx-text-sm);
      color: var(--nx-text-strong);
      display: -webkit-box;
      -webkit-line-clamp: 2;
      -webkit-box-orient: vertical;
      overflow: hidden;
    }

    .consent-copy {
      margin: 0;
      font-size: var(--nx-text-xs);
      line-height: 1.55;
      color: var(--nx-muted);
    }

    .consent-copy strong {
      color: var(--nx-text);
      font-weight: 600;
    }

    .consent-actions {
      display: flex;
      align-items: center;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
      padding-top: var(--nx-space-1);
    }

    @media (max-width: 520px) {
      .consent-actions {
        justify-content: stretch;
      }

      .consent-actions .j-btn {
        flex: 1 1 auto;
      }
    }

    @media (forced-colors: active) {
      .consent-dock,
      .consent-preview {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class NexaConsentCardComponent {
  readonly open = input(false);
  readonly provider = input<Provider>('qwen');
  readonly previewText = input<string | null>(null);
  readonly busy = input(false);

  readonly cancel = output<void>();
  readonly confirm = output<void>();

  onEscape(): void {
    if (!this.busy()) {
      this.cancel.emit();
    }
  }
}
