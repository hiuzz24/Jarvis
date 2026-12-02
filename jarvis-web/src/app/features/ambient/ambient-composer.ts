import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  input,
  output,
  viewChild,
} from '@angular/core';

import { JarvisIcon } from '../../shared/icon';
import { estimateComposerLines, evaluateAmbientComposerKeydown } from './ambient-model';

@Component({
  selector: 'nexa-ambient-composer',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (!expanded()) {
      <div class="composer-pill-row" data-no-ambient-drag (mousedown)="$event.stopPropagation()">
        <button
          type="button"
          class="composer-pill"
          [disabled]="disabled()"
          (click)="openAndFocus()"
          (focus)="onPillFocus()"
          [attr.aria-label]="draft().trim() ? 'Tiếp tục soạn tin nhắn cho NEXA' : 'Mở ô nhắn tin cho NEXA'">
          <span class="pill-text">{{ pillLabel() }}</span>
        </button>

        @if (showMic()) {
          <button
            type="button"
            class="composer-mic-btn"
            [class.idle-trigger]="idleMode()"
            [disabled]="disabled()"
            (click)="voiceClick.emit()"
            aria-label="Kích hoạt trợ lý giọng nói NEXA"
            title="Nói với NEXA">
            <jarvis-icon name="mic" [size]="13" />
          </button>
        }
      </div>
    } @else {
      <div class="composer-expanded" data-no-ambient-drag (mousedown)="$event.stopPropagation()">
        <form class="composer-box" (submit)="$event.preventDefault(); trySubmit()">
          <textarea
            #field
            class="composer-textarea"
            rows="1"
            [value]="draft()"
            [disabled]="disabled()"
            placeholder="Nhắn cho NEXA…"
            aria-label="Nhắn tin cho NEXA"
            (input)="onInput(field)"
            (keydown)="onKeyDown($event)"></textarea>

          <div class="composer-actions">
            @if (showMic()) {
              <button
                type="button"
                class="composer-mic-btn"
                [class.idle-trigger]="idleMode()"
                [disabled]="disabled()"
                (click)="voiceClick.emit()"
                aria-label="Kích hoạt trợ lý giọng nói NEXA"
                title="Nói với NEXA">
                <jarvis-icon name="mic" [size]="13" />
              </button>
            }
            <button
              type="submit"
              class="composer-send-btn"
              [disabled]="!canSend() || disabled()"
              aria-label="Gửi tin nhắn cho NEXA"
              title="Gửi (Enter)">
              <jarvis-icon name="arrow-right" [size]="13" />
            </button>
          </div>
        </form>

        @if (errorText()) {
          <p class="composer-err" role="alert">{{ errorText() }}</p>
        }
      </div>
    }
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
      min-width: 0;
    }

    .composer-pill-row {
      display: flex;
      align-items: center;
      gap: var(--nx-space-1);
      min-width: 0;
      padding-top: 2px;
    }

    .composer-pill {
      flex: 1 1 0;
      min-width: 0;
      height: 26px;
      padding: 0 var(--nx-space-2);
      border-radius: 9999px;
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-input-bg);
      color: var(--nx-muted);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-xs);
      line-height: 1;
      text-align: left;
      display: flex;
      align-items: center;
      cursor: text;
      transition: border-color var(--nx-dur-2) var(--nx-ease), color var(--nx-dur-2) var(--nx-ease);
    }

    .composer-pill:hover:not(:disabled) {
      border-color: var(--nx-border);
      color: var(--nx-text);
    }

    .composer-pill:disabled {
      opacity: 0.55;
      cursor: not-allowed;
    }

    .pill-text {
      display: block;
      width: 100%;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .composer-expanded {
      display: flex;
      flex-direction: column;
      gap: 3px;
      padding-top: 2px;
      min-width: 0;
    }

    .composer-box {
      display: flex;
      align-items: flex-end;
      gap: var(--nx-space-1);
      padding: 4px var(--nx-space-1) 4px var(--nx-space-2);
      border-radius: var(--nx-radius-md);
      border: 1px solid var(--nx-border);
      background: var(--nx-input-bg);
      transition: border-color var(--nx-dur-2) var(--nx-ease), box-shadow var(--nx-dur-2) var(--nx-ease);
    }

    .composer-box:focus-within {
      border-color: var(--nx-border-focus);
      box-shadow: 0 0 0 2px var(--nx-accent-subtle);
    }

    .composer-textarea {
      flex: 1 1 0;
      min-width: 0;
      min-height: 20px;
      max-height: 76px;
      padding: 2px 0;
      border: 0;
      background: transparent;
      color: var(--nx-text-strong);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-xs);
      line-height: 1.45;
      resize: none;
      overflow-y: auto;
    }

    .composer-textarea::placeholder {
      color: var(--nx-muted);
    }

    .composer-textarea:focus {
      outline: none;
    }

    .composer-textarea:disabled {
      opacity: 0.6;
      cursor: not-allowed;
    }

    .composer-actions {
      display: inline-flex;
      align-items: center;
      gap: 4px;
      flex-shrink: 0;
    }

    .composer-mic-btn,
    .composer-send-btn {
      width: 24px;
      height: 24px;
      display: inline-grid;
      place-items: center;
      border-radius: 9999px;
      cursor: pointer;
      flex-shrink: 0;
      transition: background var(--nx-dur-2) var(--nx-ease), color var(--nx-dur-2) var(--nx-ease);
    }

    .composer-mic-btn {
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-control-bg);
      color: var(--nx-muted);
    }

    .composer-mic-btn:hover:not(:disabled) {
      background: var(--nx-control-hover);
      color: var(--nx-text-strong);
    }

    .composer-send-btn {
      border: 1px solid var(--nx-accent);
      background: var(--nx-accent-subtle);
      color: var(--nx-text-strong);
    }

    .composer-send-btn:hover:not(:disabled) {
      background: var(--nx-accent);
      color: var(--nx-bg);
    }

    .composer-mic-btn:disabled,
    .composer-send-btn:disabled {
      opacity: 0.45;
      cursor: not-allowed;
    }

    .composer-mic-btn jarvis-icon,
    .composer-send-btn jarvis-icon {
      pointer-events: none;
    }

    .composer-pill:focus-visible,
    .composer-mic-btn:focus-visible,
    .composer-send-btn:focus-visible {
      outline: var(--nx-focus);
      outline-offset: 2px;
    }

    .composer-err {
      margin: 0;
      font-size: var(--nx-text-xs);
      line-height: 1.3;
      color: var(--nx-danger);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    @media (prefers-reduced-motion: reduce) {
      .composer-pill,
      .composer-box,
      .composer-mic-btn,
      .composer-send-btn {
        transition: none;
      }
    }

    @media (forced-colors: active) {
      .composer-pill,
      .composer-box,
      .composer-mic-btn,
      .composer-send-btn {
        border-color: ButtonBorder;
        background: ButtonFace;
        color: ButtonText;
      }
    }
  `,
})
export class AmbientComposerComponent {
  readonly draft = input<string>('');
  readonly expanded = input<boolean>(false);
  readonly disabled = input<boolean>(false);
  readonly canSend = input<boolean>(false);
  readonly showMic = input<boolean>(true);
  readonly idleMode = input<boolean>(false);
  readonly errorText = input<string>('');

  readonly draftChange = output<string>();
  readonly expandedChange = output<boolean>();
  readonly submitText = output<void>();
  readonly voiceClick = output<void>();
  readonly linesChange = output<number>();

  private readonly fieldRef = viewChild<ElementRef<HTMLTextAreaElement>>('field');
  private skipNextPillFocus = false;

  pillLabel(): string {
    const trimmed = this.draft().trim();
    if (trimmed) return trimmed;
    return this.disabled() ? 'NEXA đang xử lý…' : 'Nhắn cho NEXA…';
  }

  onPillFocus(): void {
    if (this.skipNextPillFocus) {
      this.skipNextPillFocus = false;
      return;
    }
    this.openAndFocus();
  }

  openAndFocus(): void {
    if (this.disabled()) return;
    if (!this.expanded()) {
      this.expandedChange.emit(true);
    }
    this.focusInput();
  }

  focusInput(): void {
    queueMicrotask(() => {
      const el = this.fieldRef()?.nativeElement;
      if (!el) return;
      this.syncTextareaHeight(el);
      el.focus();
      const len = el.value.length;
      el.setSelectionRange(len, len);
    });
  }

  collapseAndBlur(): void {
    this.skipNextPillFocus = true;
    const el = this.fieldRef()?.nativeElement;
    if (el) {
      el.blur();
      el.style.height = 'auto';
    }
    this.expandedChange.emit(false);
    this.linesChange.emit(1);
    setTimeout(() => {
      this.skipNextPillFocus = false;
    }, 0);
  }

  onInput(field: HTMLTextAreaElement): void {
    this.draftChange.emit(field.value);
    this.syncTextareaHeight(field);
    this.linesChange.emit(estimateComposerLines(field.value));
  }

  onKeyDown(event: KeyboardEvent): void {
    const action = evaluateAmbientComposerKeydown({
      key: event.key,
      shiftKey: event.shiftKey,
      isComposing: event.isComposing,
      keyCode: event.keyCode,
      repeat: event.repeat,
      draft: this.draft(),
      disabled: this.disabled(),
    });
    if (action === 'submit') {
      event.preventDefault();
      this.submitText.emit();
      return;
    }
    if (action === 'collapse') {
      event.preventDefault();
      event.stopPropagation();
      this.collapseAndBlur();
      return;
    }
    if (
      action === 'ignore' &&
      event.key === 'Enter' &&
      !event.shiftKey &&
      !event.isComposing &&
      event.keyCode !== 229
    ) {
      event.preventDefault();
    }
  }

  trySubmit(): void {
    if (this.disabled() || !this.draft().trim()) return;
    this.submitText.emit();
  }

  private syncTextareaHeight(el: HTMLTextAreaElement): void {
    el.style.height = 'auto';
    el.style.height = `${Math.min(76, Math.max(20, el.scrollHeight))}px`;
  }
}
