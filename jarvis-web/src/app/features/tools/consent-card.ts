import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { providerDisplayName, Provider } from '../../core/services/chat-service';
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
      (keydown.escape)="$event.stopPropagation(); onEscape()">
      <header class="consent-head">
        <div class="head-left">
          <span class="consent-icon" aria-hidden="true">
            <jarvis-icon name="lock" [size]="15" />
          </span>
          <span class="consent-title">Xác nhận gửi dữ liệu Cloud AI</span>
        </div>
        <span class="j-badge violet">
          {{ providerLabel(provider()) }}
        </span>
      </header>

      @if (previewText(); as preview) {
        <p class="consent-preview">“{{ preview }}”</p>
      }

      <p class="consent-copy">
        NEXA gửi câu lệnh, ngữ cảnh cùng nhà cung cấp và kết quả công cụ cần thiết tới
        <strong>DeepSeek API</strong>. Quyền gửi âm thanh tới Groq Whisper được cấp riêng.
        Thay đổi quyền tại <strong>Cài đặt → AI và mô hình</strong>.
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
          {{ busy() ? 'Đang gửi…' : ('Đồng ý & gửi tới ' + providerLabel(provider())) }}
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
      border-radius: 20px;
      border: 1px solid var(--nx-border-active);
      background: var(--orb-subtle);
      grid-template-columns: minmax(0, 1fr);
      overflow-wrap: anywhere;
      text-align: left;
    }

    :host-context(.card) .consent-dock { background: transparent; border: 0; }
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
      background: var(--orb-subtle);
      border: 1px solid var(--nx-border-subtle);
      font-size: var(--nx-text-sm);
      color: var(--nx-text-strong);
      max-height: 100px;
      overflow-y: auto;
      white-space: pre-wrap;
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
  readonly providerLabel = providerDisplayName;
  readonly open = input(false);
  readonly provider = input<Provider>('deepseek');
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
