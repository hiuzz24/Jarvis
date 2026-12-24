import { ChangeDetectionStrategy, Component, ElementRef, signal, input, output, viewChild } from '@angular/core';
import { evaluateAmbientComposerKeydown } from '../../features/ambient/ambient-model';
import type { EdgeState } from '../../core/design/command-surface';
import type { ComposerStatusTone } from '../../core/chat/approval-dock-model';
import { VisionComponent } from './vision';
import { JarvisIcon } from '../icon';

@Component({
  selector: 'nexa-composer',
  imports: [JarvisIcon, VisionComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @defer (when vision()) {
      @if (vision()) { <nexa-vision (dismissed)="vision.set(false)" /> }
    }
    <div class="composer-shell">
      <form class="composer-box" [attr.data-edge]="edge()" (submit)="$event.preventDefault(); onSubmit()">
        <button type="button" class="nx-icon-btn vision-trigger" [hidden]="!panel()" aria-label="Hỏi về màn hình" title="Hỏi về màn hình"
          (click)="vision.set(true)">
          <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path d="M3 8V4h4m10 0h4v4M3 16v4h4m10 0h4v-4M2 12Q12 0 22 12Q12 24 2 12Z" stroke-linejoin="round"/>
            <circle cx="12" cy="12" r="2.7"/>
          </svg>
        </button>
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
              [class.listening]="edge() === 'listening'"
              (click)="voiceClick.emit()"
              [attr.aria-label]="edge() === 'listening' ? 'Dừng nghe' : 'Nói lệnh'"
              [title]="edge() === 'listening' ? 'Dừng nghe' : 'Nói lệnh'">
              <jarvis-icon name="mic" [size]="17" />
            </button>
          }

          @if (canStop() && panel()) {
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
            [hidden]="!panel() && !value().trim()"
            aria-label="Gửi yêu cầu" title="Gửi lệnh (Enter)">
            <jarvis-icon name="arrow-right" [size]="19" />
          </button>
          <button type="button" class="panel-trigger" [attr.aria-expanded]="panel()"
            aria-controls="nexa-panel" [attr.aria-label]="panel() ? 'Thu gọn bảng' : 'Mở menu NEXA'"
            [title]="panel() ? 'Thu gọn bảng' : 'Nhật ký, các phiên và cài đặt (Alt+Space)'"
            (click)="togglePanel.emit()">
            <jarvis-icon [name]="panel() ? 'x' : 'more'" [size]="17" />
          </button>
        </div>
      </form>

      <div class="composer-status-row" [class.sr-only]="!panel() || models().length < 2" [attr.data-tone]="statusTone()" [attr.data-edge]="edge()">
        <div class="status-indicator" role="status" aria-live="polite">
          <span class="composer-status-dot" [class.pulse]="statusPulse()" aria-hidden="true"></span>
          <span class="composer-status-text" [title]="statusText()">
            {{ statusText().startsWith('Sẵn sàng ·') ? 'Sẵn sàng' : statusText() }}
          </span>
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
    :host { display: block; min-width:0; }
    :host([hidden]) {display:none}
    [hidden] { display: none !important; }
    .composer-box { display:flex; min-width:0; gap:5px; align-items:center; margin:0; }
    .composer-textarea {
      flex:1; min-width:0; max-height:44px; resize:none; outline:none;
      color:var(--nx-text-strong); background:transparent; padding:2px 0; border:0;
      font:400 14px/20px var(--nx-font-sans); overflow-y:auto;
    }
    .composer-textarea::placeholder { color:var(--nx-muted); opacity:.86; }
    .composer-actions { display:flex; flex:none; align-items:center; gap:5px; }
    .vision-trigger, .voice-trigger, .send-btn, .panel-trigger {
      width:36px; height:36px; min-width:0; min-height:0; flex:none;
      display:grid; place-items:center; border-radius:50%; border:0; padding:0; cursor:pointer;
      background:transparent; color:var(--nx-text);
    }
    .vision-trigger, .panel-trigger { width:30px; height:30px; color:var(--nx-muted); }
    .panel-trigger:hover, .voice-trigger:hover, .vision-trigger:hover, .voice-trigger.listening { background:var(--orb-hover); }
    .voice-trigger.listening { color:var(--orb-c1); outline:1px solid currentColor; }
    .send-btn { background:var(--orb-hover); color:var(--nx-text-strong); }
    .send-btn:not(:disabled):hover { background:var(--orb-c1); color:rgb(2,6,23); }
    .send-btn:disabled { opacity:.58; cursor:not-allowed; }
    @media(max-width:380px) {
      .composer-actions { gap:1px; }
      .voice-trigger, .send-btn { width:30px; height:30px; }
      .vision-trigger,.panel-trigger { width:25px; }
      .composer-textarea { font-size:13px; }
    }
    .send-btn:focus-visible, .stop-btn:focus-visible, .composer-model-select:focus-visible {
      outline:var(--nx-focus); outline-offset:2px;
    }
    .stop-btn { display:flex; align-items:center; gap:5px; height:32px; padding:0 10px;
      font:600 12px/1 var(--nx-font-sans); background:var(--nx-danger-subtle);
      color:var(--nx-danger); border-radius:20px; border:0; cursor:pointer; }
    .stop-btn:disabled { cursor:wait; }
    .composer-status-row {
      display:flex; align-items:center; justify-content:space-between; gap:8px;
      color:var(--nx-muted); margin-top:7px; padding-inline:9px; font-size:11px; line-height:1.4; --status:var(--nx-ok);
    }
    .status-indicator { display:flex; align-items:center; gap:6px; min-width:0; }
    .composer-status-dot { flex:none; width:6px; height:6px; border-radius:50%; background:var(--status); }
    .composer-status-row[data-tone='info'], .composer-status-row[data-edge='listening'] { --status:var(--nx-info); }
    .composer-status-row[data-edge='executing'] { --status:var(--nx-mint); }
    .composer-status-row[data-tone='warn'] { --status:var(--nx-warn); }
    .composer-status-dot.pulse { animation:pulse 1s ease-in-out infinite alternate; }
    .composer-model-select, .composer-model-pill { font:inherit; color:var(--nx-muted); flex:none; max-width:40%; }
    .composer-model-select { background:transparent; border:0; cursor:pointer; }
    .composer-model-select option { background:var(--nx-bg-raised); color:var(--nx-text); }
    @keyframes pulse { to { opacity:.45; } }
    @media(max-width:360px) { .stop-btn span {display:none} .composer-model-pill {display:none} }
    @media(forced-colors:active) { .stop-btn, .send-btn, .voice-trigger { border:1px solid ButtonText; } }
  `,
})
export class NexaComposerComponent {
  private readonly field = viewChild<ElementRef<HTMLTextAreaElement>>('field');

  readonly vision = signal(false);
  readonly panel = input(false);
  readonly togglePanel = output<void>();
  readonly value = input('');
  readonly placeholder = input('Nhập yêu cầu hoặc nhấn Enter...');
  readonly busy = input(false);
  readonly canSubmit = input(true);
  readonly showVoice = input(true);
  readonly canStop = input(false);
  readonly stopping = input(false);
  readonly edge = input<EdgeState>('ready');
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
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
      event.preventDefault();
      if (evaluateAmbientComposerKeydown({
        key: event.key, isComposing: event.isComposing, keyCode: event.keyCode, shiftKey: event.shiftKey,
        repeat: event.repeat, draft: this.value(), disabled: this.busy() || !this.canSubmit(),
      }) === 'submit') this.onSubmit();
    }
  }

  onSubmit(): void {
    if (!this.canSend()) return;
    this.submitRequest.emit();
    const el = this.field()?.nativeElement;
    if (el) el.style.height = 'auto';
  }
}
