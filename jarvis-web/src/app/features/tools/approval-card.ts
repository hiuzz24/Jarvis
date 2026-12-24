import { DatePipe, KeyValuePipe } from '@angular/common';
import {
  afterRenderEffect,
  ChangeDetectionStrategy,
  ElementRef,
  viewChild,
  Component,
  computed,
  effect,
  input,
  output,
  signal,
} from '@angular/core';

import {
  buildTrustConfirmationText,
  canTrustApproval,
  describeApprovalIntent,
  formatApprovalCountdown,
  selectApprovalQueueState,
  stepApprovalSelection,
} from '../../core/chat/approval-dock-model';
import { approvalShortcut } from '../../core/design/command-surface';
import { ToolRequest } from '../../core/models/tool';
import { fieldLabel, fieldValue, risks, toolName } from '../../core/models/tool-vi';
import { JarvisIcon } from '../../shared/icon';

@Component({
  selector: 'nexa-approval-card',
  imports: [DatePipe, KeyValuePipe, JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section
      #dock class="approval-dock"
      role="region"
      tabindex="0"
      aria-label="Yêu cầu xác nhận tác vụ"
      (focusin)="focusedRequestId = activeRequest()?.id"
      (keydown)="onDecisionKey($event)"
      [hidden]="!hasPending()"
      [attr.data-risk]="activeRequest()?.riskLevel ?? ''"
      [attr.data-request-id]="activeRequest()?.id ?? ''">
      @if (activeRequest(); as item) {
        <header class="approval-head">
          <div class="head-left">
            <span class="head-icon" [class.high-risk]="item.riskLevel === 'HIGH'" aria-hidden="true">
              <jarvis-icon [name]="item.riskLevel === 'HIGH' ? 'alert' : 'shield'" [size]="15" />
            </span>
            <div class="head-titles">
              <span class="head-title">{{ fallbackToolName(item) }}</span>
              @if (queueState().hasMultiple) {
                <div class="queue-nav" role="group" aria-label="Hàng đợi yêu cầu chờ duyệt">
                  <button
                    type="button"
                    class="queue-btn"
                    (click)="step(-1)"
                    aria-label="Yêu cầu trước"
                    title="Yêu cầu trước">
                    <jarvis-icon name="chevron-left" [size]="13" />
                  </button>
                  <span class="queue-counter">{{ queueState().activeIndex + 1 }}/{{ queueState().count }}</span>
                  <button
                    type="button"
                    class="queue-btn"
                    (click)="step(1)"
                    aria-label="Yêu cầu tiếp theo"
                    title="Yêu cầu tiếp theo">
                    <jarvis-icon name="chevron-right" [size]="13" />
                  </button>
                </div>
              }
            </div>
          </div>

          <div class="head-right">
            @if (item.riskLevel) {
              <span
                class="j-badge"
                [class]="item.riskLevel === 'HIGH' ? 'danger' : item.riskLevel === 'MEDIUM' ? 'warning' : 'info'">
                Rủi ro {{ riskLabel(item.riskLevel) }}
              </span>
            }

            @if (countdown().label; as label) {
              <span
                class="j-badge countdown-badge"
                [class]="countdown().expired || countdown().urgent ? 'danger' : 'warning'"
                [attr.aria-label]="'Thời hạn phê duyệt: ' + label">
                <jarvis-icon name="clock" [size]="11" />
                <span>{{ label }}</span>
              </span>
            }

            <button
              type="button"
              class="collapse-btn"
              (click)="toggleCollapsed()"
              [attr.aria-expanded]="!collapsed()"
              aria-controls="approval-card-body">
              <span>{{ collapsed() ? 'Mở rộng' : 'Thu gọn' }}</span>
              <jarvis-icon [name]="collapsed() ? 'chevron-up' : 'chevron-down'" [size]="13" />
            </button>
          </div>
        </header>
        @if (item.toolCode === 'window_input_action' && item.arguments['execution_mode'] === 'DRIVE') {
          <p class="consent-copy">Khi cho phép, NEXA có thể trả tiêu điểm từ cửa sổ xác nhận về đúng cửa sổ đích đã xác minh để gửi chuột/phím.</p>
        }

        @if (collapsed()) {
          <p class="collapsed-preview">{{ intentText() }}</p>
        }

        <div id="approval-card-body" class="approval-body" [hidden]="collapsed()">
          <p class="approval-intent">{{ intentText() }}</p>

          <p class="approval-meta">
            <span>Thiết bị: <strong>{{ item.deviceName }}</strong></span>
            @if (item.application; as app) {
              <span>· {{ app.name }} · <bdi>{{ app.target }}</bdi></span>
            }
            @if (item.approval?.expiresAt; as exp) {
              <span>· Hết hạn lúc {{ exp | date:'HH:mm:ss' }}</span>
            }
          </p>

          <details class="approval-tech">
            <summary>Chi tiết kỹ thuật</summary>
            <dl class="tech-grid">
              <div>
                <dt>Công cụ</dt>
                <dd class="mono">{{ item.toolCode }}</dd>
              </div>
              @if (item.application; as app) {
                <div>
                  <dt>Ứng dụng</dt>
                  <dd>{{ app.name }}</dd>
                </div>
                <div>
                  <dt>Đích thực thi</dt>
                  <dd class="mono">{{ app.target }}</dd>
                </div>
              } @else {
                @for (entry of item.arguments | keyvalue; track entry.key) {
                  <div>
                    <dt>{{ label(entry.key) }}</dt>
                    <dd class="mono">{{ value(entry.value) }}</dd>
                  </div>
                }
              }
            </dl>
          </details>

          @if (countdown().expired) {
            <p class="expired-note" role="status">Yêu cầu có thể đã hết thời hạn duyệt trên máy chủ.</p>
          }

          @if (error()) {
            <p class="approval-error" role="alert">{{ error() }}</p>
          }

          <div class="approval-actions">
            <button
              type="button"
              class="j-btn danger sm"
              [attr.aria-keyshortcuts]="compact() ? 'Escape Alt+n' : 'Alt+n'"
              [title]="compact() ? 'Từ chối (Esc khi thẻ có tiêu điểm)' : 'Từ chối (Alt+N khi thẻ có tiêu điểm)'"
              (click)="emitDecision(false)"
              [disabled]="busy()">
              Từ chối <kbd aria-hidden="true">{{ compact() ? 'Esc' : 'Alt+N' }}</kbd>
            </button>

            @if (canTrust()) {
              <button
                type="button"
                class="j-btn secondary sm"
                (click)="trust()"
                [disabled]="busy()">
                Luôn cho phép trong phạm vi này
              </button>
            }

            <button
              type="button"
              class="j-btn sm"
              [attr.aria-keyshortcuts]="compact() ? 'Enter Alt+y' : 'Alt+y'"
              [title]="compact() ? 'Cho phép lần này (Enter khi thẻ có tiêu điểm)' : 'Cho phép lần này (Alt+Y khi thẻ có tiêu điểm)'"
              (click)="emitDecision(true)"
              [disabled]="busy() || countdown().expired">
              {{ busy() ? 'Đang lưu…' : 'Cho phép' }} <kbd aria-hidden="true">{{ compact() ? 'Enter' : 'Alt+Y' }}</kbd>
            </button>
          </div>
        </div>
      }
    </section>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }

    .approval-dock[hidden],
    .approval-body[hidden] {
      display: none;
    }

    .approval-dock {
      display: grid;
      gap: var(--nx-space-2);
      padding: var(--nx-space-3);
      border-radius: 16px;
      border: 1px solid var(--orb-divider);
      background: linear-gradient(120deg, var(--nx-warn-subtle), transparent 75%);
      grid-template-columns: minmax(0, 1fr);
      overflow-wrap: anywhere;
      text-align: left;
      transition: border-color var(--nx-dur-2) var(--nx-ease);
    }

    .approval-dock:focus-visible {
      outline: 2px solid var(--nx-accent);
      outline-offset: -4px;
    }

    .approval-dock[data-risk='HIGH'] {
      border-color: var(--nx-danger);
    }

    .approval-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
    }

    .head-left {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
      min-width: 0;
    }

    .head-icon {
      width: 26px;
      height: 26px;
      border-radius: var(--nx-radius-md);
      background: var(--nx-warn-subtle);
      color: var(--nx-warn);
      display: inline-grid;
      place-items: center;
      flex-shrink: 0;
    }

    .head-icon.high-risk {
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
    }

    .head-titles {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
    }

    .head-title {
      font-family: var(--nx-font-display);
      font-size: 15px;
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .queue-nav {
      display: inline-flex;
      align-items: center;
      gap: 2px;
      padding: 1px var(--nx-space-1);
      border-radius: 9999px;
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-control-bg);
    }

    .queue-btn {
      width: 28px;
      height: 28px;
      display: inline-grid;
      place-items: center;
      border: 0;
      border-radius: 9999px;
      background: transparent;
      color: var(--nx-muted);
      cursor: pointer;
    }

    .queue-btn:hover {
      background: var(--nx-control-hover);
      color: var(--nx-text-strong);
    }

    .queue-counter {
      font-family: var(--nx-font-mono);
      font-size: 12px;
      color: var(--nx-text-strong);
      padding: 0 var(--nx-space-1);
    }

    .head-right {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--nx-space-1);
    }

    .countdown-badge {
      font-variant-numeric: tabular-nums;
    }

    .collapse-btn {
      display: inline-flex;
      align-items: center;
      gap: 3px;
      padding: 2px var(--nx-space-2);
      border-radius: var(--nx-radius-sm);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-control-bg);
      color: var(--nx-muted);
      font-family: var(--nx-font-sans);
      font-size: 12px;
      font-weight: 500;
      cursor: pointer;
    }

    .collapse-btn:hover {
      background: var(--nx-control-hover);
      color: var(--nx-text-strong);
    }

    .collapsed-preview {
      margin: 0;
      font-size: var(--nx-text-sm);
      color: var(--nx-text);
      white-space: normal;
      overflow-wrap: anywhere;
    }

    .approval-body {
      display: grid;
      grid-template-columns: minmax(0, 1fr);
      gap: var(--nx-space-2);
      padding-top: var(--nx-space-1);
      border-top: 1px solid var(--nx-border-subtle);
    }

    .approval-intent {
      margin: 0;
      font-size: var(--nx-text-md);
      font-weight: 500;
      line-height: 1.5;
      color: var(--nx-text-strong);
      overflow-wrap: anywhere;
    }

    .approval-meta {
      margin: 0;
      display: flex;
      flex-wrap: wrap;
      gap: var(--nx-space-1);
      font-size: 12px;
      color: var(--nx-muted);
    }

    .approval-tech {
      font-size: 12px;
      color: var(--nx-muted);
    }

    .approval-tech summary {
      cursor: pointer;
      user-select: none;
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-1);
    }

    .tech-grid {
      margin: var(--nx-space-2) 0 0;
      padding: var(--nx-space-2) var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      background: var(--nx-bg-subtle);
      border: 1px solid var(--nx-border-subtle);
      display: grid;
      gap: var(--nx-space-1);
    }

    .tech-grid > div {
      display: grid;
      grid-template-columns: 112px minmax(0, 1fr);
      gap: var(--nx-space-2);
    }

    dt {
      color: var(--nx-muted);
    }

    dd {
      margin: 0;
      color: var(--nx-text);
      overflow-wrap: anywhere;
    }

    .mono {
      font-family: var(--nx-font-mono);
      font-size: 12px;
    }

    .expired-note {
      margin: 0;
      padding: var(--nx-space-1) var(--nx-space-2);
      border-radius: var(--nx-radius-sm);
      background: var(--nx-warn-subtle);
      color: var(--nx-warn);
      font-size: 12px;
    }

    .approval-error {
      margin: 0;
      padding: var(--nx-space-2) var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
      font-size: var(--nx-text-sm);
    }

    .approval-actions {
      display: flex;
      align-items: center;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
      padding-top: var(--nx-space-1);
    }

    .approval-actions .j-btn {
      border-radius: 16px;
      min-height: 38px;
      white-space: normal;
      text-align: center;
      font-size: 13px;
    }
    .approval-actions kbd {
      padding: 2px 4px;
      border-radius: 5px;
      background: color-mix(in srgb, currentColor 9%, transparent);
      font: 500 11px var(--nx-font-mono);
    }
    .approval-actions .secondary { font-size: 12px; }
    .head-titles { min-width: 0; }

    @media (max-width: 520px) {
      .tech-grid > div {
        grid-template-columns: minmax(0, 1fr);
      }

      .approval-actions {
        display: grid;
        grid-template-columns: minmax(0, 1fr) minmax(0, 1.25fr);
      }
      .approval-actions .secondary { grid-area: 2 / 1 / 3 / 3; }
      .approval-actions .j-btn { padding: 6px; }

      .approval-actions .j-btn {
        flex: 1 1 auto;
      }
    }

    :host-context(.card) .approval-dock:focus-visible {
      outline-color: var(--nx-warn);
      outline-offset: -2px;
      outline-width: 1px;
      border-radius: 20px;
    }
    :host-context(.card) .approval-dock {
      background: transparent;
      border: 0;
      padding: 13px 15px;
    }
    .approval-actions { display: grid; grid-template-columns: 1fr 1.12fr; }
    .approval-actions .secondary { grid-area: 2 / 1 / 3 / 3; min-height: 28px; font-weight: 500; }
    .approval-actions .j-btn:not(.danger):not(.secondary) { color:var(--orb-solid-ink); background:var(--orb-solid); }
    .approval-actions .j-btn { padding: 6px; gap: 5px; }
    .approval-intent { font-size: 13px; }
    @media (prefers-reduced-motion: reduce) {
      .approval-dock {
        transition: none;
      }
    }

    @media (forced-colors: active) {
      .approval-dock,
      .queue-nav,
      .collapse-btn,
      .tech-grid {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class NexaApprovalCardComponent {
  readonly label = fieldLabel;
  readonly value = fieldValue;
  readonly fallbackToolName = (item: ToolRequest) => {
    const label = toolName(item);
    return label === item.toolCode ? 'Yêu cầu xác nhận' : label;
  };

  readonly queue = input<readonly ToolRequest[]>([]);
  readonly selectedId = input<string | null>(null);
  readonly compact = input(false);
  readonly presented = input(true);
  readonly collapsed = input(false);
  readonly busy = input(false);
  readonly error = input('');
  readonly videoTitlesByRequestId = input<Readonly<Record<string, string>>>({});

  readonly decision = output<{
    readonly request: ToolRequest;
    readonly allow: boolean | 'trust';
  }>();
  readonly selectedIdChange = output<string | null>();
  readonly collapsedChange = output<boolean>();

  private readonly dock = viewChild<ElementRef<HTMLElement>>('dock');
  private readonly nowMs = signal(Date.now());

  readonly queueState = computed(() =>
    selectApprovalQueueState(this.queue(), this.selectedId()),
  );
  readonly activeRequest = computed(() => this.queueState().activeItem);
  readonly hasPending = computed(() => this.queueState().count > 0);

  readonly countdown = computed(() =>
    formatApprovalCountdown(this.activeRequest()?.approval?.expiresAt, this.nowMs()),
  );

  readonly intentText = computed(() => {
    const item = this.activeRequest();
    if (!item) return '';
    return describeApprovalIntent(item, {
      videoTitle: this.videoTitlesByRequestId()[item.id] ?? null,
    });
  });

  readonly canTrust = computed(() => canTrustApproval(this.activeRequest()));

  constructor() {
    afterRenderEffect(() => {
      const request = this.activeRequest();
      const dock = this.dock()?.nativeElement;
      const focused = document.activeElement;
      // Do not steal composing focus or arm the next item in a queue automatically.
      if (!this.presented() || !request || !dock?.getClientRects().length || !document.hasFocus() ||
          this.focusedRequestId || (focused && focused !== document.body && !focused.closest('nexa-orb'))) return;
      dock.focus({ preventScroll: true });
    });
    effect((onCleanup) => {
      if (!this.hasPending()) { this.focusedRequestId = undefined; return; }
      this.nowMs.set(Date.now());
      const timer = setInterval(() => this.nowMs.set(Date.now()), 1000);
      onCleanup(() => clearInterval(timer));
    });
  }

  riskLabel(riskLevel: 'LOW' | 'MEDIUM' | 'HIGH'): string {
    return risks[riskLevel] ?? riskLevel;
  }

  step(delta: -1 | 1): void {
    const nextId = stepApprovalSelection(
      this.queueState().queue,
      this.activeRequest()?.id ?? null,
      delta,
    );
    this.selectedIdChange.emit(nextId);
  }

  toggleCollapsed(): void {
    this.collapsedChange.emit(!this.collapsed());
  }

  focusedRequestId?: string;

  onDecisionKey(event: KeyboardEvent): void {
    const item = this.activeRequest();
    const target = event.target;
    if (!(target instanceof HTMLElement) || target !== document.activeElement ||
        target.isContentEditable || target.closest('input, textarea, select, [role="textbox"]')) return;
    // Do not let a held Enter re-trigger a native button on the next request.
    if (event.key === 'Enter' && (event.repeat || event.isComposing || event.keyCode === 229 ||
        this.focusedRequestId !== item?.id)) { event.preventDefault(); return; }
    if (event.keyCode === 229) return;
    // Esc in the full panel collapses it, never silently denies a pending request.
    const plainKeys = this.compact() && (target === event.currentTarget || event.key === 'Escape');
    const allow = approvalShortcut(event,
      !!item?.approval?.id && this.focusedRequestId === item.id && !this.collapsed() &&
      !this.busy() && !this.countdown().expired, plainKeys);
    if (allow === null) return;
    event.preventDefault();
    event.stopPropagation();
    this.emitDecision(allow);
  }

  emitDecision(allow: boolean | 'trust'): void {
    const req = this.activeRequest();
    if (!req || this.busy() || (allow && this.countdown().expired)) return;
    this.decision.emit({ request: req, allow });
  }

  trust(): void {
    const req = this.activeRequest();
    if (!req || !this.canTrust() || this.busy()) return;
    if (window.confirm(buildTrustConfirmationText(req))) {
      this.decision.emit({ request: req, allow: 'trust' });
    }
  }
}
