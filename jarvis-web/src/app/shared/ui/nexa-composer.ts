import { ChangeDetectionStrategy, Component, ElementRef, HostListener, input, output, viewChild } from '@angular/core';
import { JarvisIcon } from '../icon';

@Component({
  selector: 'nexa-composer',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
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
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }

    .composer-box {
      display: flex;
      align-items: flex-end;
      gap: 0.5rem;
      width: 100%;
      padding: 0.6rem 0.72rem 0.6rem 1rem;
      border-radius: 1rem;
      background: rgba(255, 255, 255, 0.048);
      border: 1px solid var(--nx-border);
      transition: border-color 180ms ease, box-shadow 180ms ease;
    }

    .composer-box:focus-within {
      border-color: var(--nx-border-lavender);
      box-shadow: 0 0 18px rgba(169, 154, 245, 0.14);
    }

    .composer-textarea {
      flex: 1;
      min-width: 0;
      min-height: 24px;
      max-height: 144px;
      padding: 0.25rem 0;
      border: 0;
      background: transparent;
      color: var(--nx-text-soft);
      font-family: var(--nx-font-sans);
      font-size: 0.875rem;
      line-height: 1.55;
      resize: none;
      overflow-y: auto;
    }

    .composer-textarea::placeholder {
      color: var(--nx-text-faint);
    }

    .composer-textarea:focus {
      outline: none;
    }

    .composer-actions {
      display: flex;
      align-items: center;
      gap: 0.35rem;
      flex-shrink: 0;
      padding-bottom: 1px;
    }

    .send-btn {
      width: 32px;
      height: 32px;
      display: inline-grid;
      place-items: center;
      border-radius: 0.625rem;
      border: 0;
      background: rgba(255, 255, 255, 0.14);
      color: var(--nx-text);
      cursor: pointer;
      transition: background 150ms ease, opacity 150ms ease;
    }

    .send-btn:hover:not(:disabled) {
      background: rgba(169, 154, 245, 0.36);
      color: var(--nx-pearl);
    }

    .send-btn:disabled {
      opacity: 0.36;
      cursor: not-allowed;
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
  readonly variant = input<'empty' | 'docked'>('docked');
  readonly inputId = input('nexa-composer-input');
  readonly sendBtnId = input('focus-send-btn');

  readonly valueChange = output<string>();
  readonly submitRequest = output<void>();
  readonly voiceClick = output<void>();

  canSend(): boolean {
    return this.canSubmit() && !this.busy() && this.value().trim().length > 0;
  }

  focus(): void {
    queueMicrotask(() => this.field()?.nativeElement.focus());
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
