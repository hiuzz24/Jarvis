import { ChangeDetectionStrategy, Component, ElementRef, input, output, viewChild } from '@angular/core';
import type { ComposerStatusTone } from '../../core/chat/approval-dock-model';
import { JarvisIcon } from '../icon';

@Component({
  selector: 'nexa-composer',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="composer-shell">
      <form class="composer-box" [class.compact-dock]="variant() === 'empty'" (submit)="$event.preventDefault(); onSubmit()">
        <label class="sr-only" [attr.for]="inputId()">{{ placeholder() }}</label>
        <textarea
          #field
          [id]="inputId()"
          class="composer-textarea"
          rows="1"
          [value]="value()"
          [placeholder]="placeholder()"
          [attr.aria-label]="placeholder()"
          (input)="handleInput(field)"
          (keydown)="onKeyDown($event)"></textarea>

        <div class="composer-actions">
          @if (showVoice()) {
            <button
              type="button"
              class="nx-icon-btn voice-trigger"
              (click)="voiceClick.emit()"
              aria-label="Kích hoạt trợ lý giọng nói NEXA"
              title="Chế độ Giọng nói (Ambient)">
              <jarvis-icon name="mic" [size]="16" />
            </button>
          }

          @if (canStop()) {
            <button
              id="focus-stop-btn"
              type="button"
              class="stop-btn"
              [disabled]="stopping()"
              (click)="stopRequest.emit()"
              aria-label="Dừng xử lý lượt hiện tại">
              <jarvis-icon name="stop" [size]="13" />
              <span>{{ stopping() ? 'Đang dừng…' : 'Dừng' }}</span>
            </button>
          }

          <button
            [id]="sendBtnId()"
            type="submit"
            class="send-btn"
            [disabled]="!canSend()"
            aria-label="Gửi yêu cầu">
            <jarvis-icon name="arrow-right" [size]="15" />
          </button>
        </div>
      </form>

      <div class="composer-status-row" [attr.data-tone]="statusTone()">
        <div class="status-indicator" role="status" aria-live="polite">
          <span class="composer-status-dot" [class.pulse]="statusPulse()" aria-hidden="true"></span>
          <span class="composer-status-text">{{ statusText() }}</span>
        </div>

        @if (models().length > 1) {
          <select
            class="composer-model-select"
            aria-label="Chọn mô hình AI"
            [value]="selectedModel()"
            (change)="onModelSelect($event)">
            @for (opt of models(); track opt.value) {
              <option [value]="opt.value" [selected]="opt.value === selectedModel()">{{ opt.label }}</option>
            }
          </select>
        } @else if (models().length === 1) {
          <span class="composer-model-pill">{{ models()[0].label }}</span>
        }
      </div>
    </div>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }

    .composer-shell {
      display: grid;
      gap: 4px;
      width: 100%;
    }

    .composer-box {
      display: flex;
      align-items: flex-end;
      gap: var(--nx-space-2);
      width: 100%;
      padding: var(--nx-space-2) var(--nx-space-3) var(--nx-space-2) var(--nx-space-4);
      border-radius: var(--nx-radius-lg);
      background: var(--nx-input-bg);
      border: 1px solid var(--nx-border);
      transition: border-color var(--nx-dur-3) var(--nx-ease), box-shadow var(--nx-dur-3) var(--nx-ease);
    }

    .composer-box:focus-within {
      border-color: var(--nx-accent);
      box-shadow: 0 0 0 2px var(--nx-accent-subtle);
    }

    .composer-textarea {
      flex: 1;
      min-width: 0;
      min-height: 24px;
      max-height: 144px;
      padding: var(--nx-space-1) 0;
      border: 0;
      background: transparent;
      color: var(--nx-text-strong);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-md);
      line-height: 1.55;
      resize: none;
      overflow-y: auto;
    }

    .composer-textarea::placeholder {
      color: var(--nx-muted);
    }

    .composer-textarea:focus {
      outline: none;
    }

    .composer-actions {
      display: flex;
      align-items: center;
      gap: var(--nx-space-1);
      flex-shrink: 0;
      padding-bottom: 1px;
    }

    .stop-btn {
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-1);
      height: 32px;
      padding: 0 var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      border: 1px solid var(--nx-border);
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-sm);
      font-weight: 600;
      cursor: pointer;
      white-space: nowrap;
      transition: opacity var(--nx-dur-2) var(--nx-ease), border-color var(--nx-dur-2) var(--nx-ease);
    }

    .stop-btn:hover:not(:disabled) {
      border-color: var(--nx-danger);
    }

    .stop-btn:disabled {
      opacity: 0.55;
      cursor: not-allowed;
    }

    .send-btn {
      width: 32px;
      height: 32px;
      display: inline-grid;
      place-items: center;
      border-radius: var(--nx-radius-md);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-accent);
      color: var(--nx-on-accent);
      cursor: pointer;
      transition: opacity var(--nx-dur-2) var(--nx-ease);
    }

    .send-btn:hover:not(:disabled),
    .send-btn:focus-visible:not(:disabled) {
      opacity: 0.9;
    }

    .send-btn:focus-visible {
      outline: var(--nx-focus);
      outline-offset: 2px;
    }

    .send-btn:disabled {
      background: var(--nx-control-bg);
      color: var(--nx-muted);
      opacity: 0.5;
      cursor: not-allowed;
    }

    .composer-status-row {
      height: 26px;
      min-height: 26px;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--nx-space-2);
      padding: 0 var(--nx-space-1);
      overflow: hidden;
    }

    .status-indicator {
      display: flex;
      align-items: center;
      gap: 6px;
      min-width: 0;
      flex: 1;
    }

    .composer-status-dot {
      width: 7px;
      height: 7px;
      border-radius: 9999px;
      background: var(--nx-muted);
      opacity: 0.55;
      flex-shrink: 0;
    }

    .composer-status-row[data-tone='info'] .composer-status-dot {
      background: var(--nx-info);
      opacity: 1;
    }

    .composer-status-row[data-tone='warn'] .composer-status-dot {
      background: var(--nx-warn);
      opacity: 1;
    }

    .composer-status-dot.pulse {
      animation: composer-status-pulse 1.6s ease-in-out infinite;
    }

    @keyframes composer-status-pulse {
      0%,
      100% {
        opacity: 1;
        transform: scale(1);
      }
      50% {
        opacity: 0.45;
        transform: scale(0.85);
      }
    }

    .composer-status-text {
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      font-size: var(--nx-text-xs);
      line-height: 20px;
      color: var(--nx-muted);
    }

    .composer-status-row[data-tone='info'] .composer-status-text {
      color: var(--nx-text);
    }

    .composer-status-row[data-tone='warn'] .composer-status-text {
      color: var(--nx-warn);
      font-weight: 500;
    }

    .composer-model-select,
    .composer-model-pill {
      flex-shrink: 0;
      max-width: 164px;
      height: 22px;
      padding: 0 var(--nx-space-2);
      border-radius: var(--nx-radius-sm);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-control-bg);
      color: var(--nx-muted);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-xs);
      line-height: 20px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .composer-model-select {
      cursor: pointer;
    }

    .composer-model-select:hover {
      border-color: var(--nx-border);
      color: var(--nx-text-strong);
    }

    .composer-model-select option {
      background: var(--nx-bg-raised);
      color: var(--nx-text);
    }

    @media (max-width: 480px) {
      .composer-model-select,
      .composer-model-pill {
        max-width: 118px;
      }
    }

    @media (prefers-reduced-motion: reduce) {
      .composer-box,
      .stop-btn,
      .send-btn {
        transition: none;
      }

      .composer-status-dot.pulse {
        animation: none;
      }
    }

    @media (forced-colors: active) {
      .composer-box,
      .stop-btn,
      .send-btn,
      .composer-model-select,
      .composer-model-pill {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class NexaComposerComponent {
  private readonly field = viewChild<ElementRef<HTMLTextAreaElement>>('field');

  readonly value = input('');
  readonly placeholder = input('Nhập yêu cầu hoặc nhấn Enter...');
  readonly busy = input(false);
  readonly canSubmit = input(true);
  readonly showVoice = input(true);
  readonly canStop = input(false);
  readonly stopping = input(false);
  readonly variant = input<'empty' | 'docked'>('docked');
  readonly inputId = input('nexa-composer-input');
  readonly sendBtnId = input('focus-send-btn');
  readonly statusText = input('Sẵn sàng · Enter gửi, Shift+Enter xuống dòng');
  readonly statusTone = input<ComposerStatusTone>('idle');
  readonly statusPulse = input(false);
  readonly models = input<readonly { readonly value: string; readonly label: string }[]>([]);
  readonly selectedModel = input('');

  readonly valueChange = output<string>();
  readonly submitRequest = output<void>();
  readonly stopRequest = output<void>();
  readonly voiceClick = output<void>();
  readonly modelChange = output<string>();

  canSend(): boolean {
    return this.canSubmit() && !this.busy() && this.value().trim().length > 0;
  }

  focus(): void {
    queueMicrotask(() => this.field()?.nativeElement.focus());
  }

  onModelSelect(event: Event): void {
    const value = (event.target as HTMLSelectElement | null)?.value;
    if (value) this.modelChange.emit(value);
  }

  handleInput(el: HTMLTextAreaElement): void {
    el.style.height = 'auto';
    el.style.height = `${Math.min(el.scrollHeight, 144)}px`;
    this.valueChange.emit(el.value);
  }

  onKeyDown(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      if (!event.repeat) this.onSubmit();
    }
  }

  onSubmit(): void {
    if (!this.canSend()) return;
    this.submitRequest.emit();
    const el = this.field()?.nativeElement;
    if (el) el.style.height = 'auto';
  }
}
