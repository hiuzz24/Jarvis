import { DatePipe, JsonPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';

import { ToolRequest, ToolStatus } from '../core/models/tool';
import { fieldLabel, fieldValue, toolError, toolName, toolsVi } from '../core/models/tool-vi';
import { JarvisIcon, JarvisIconName } from './icon';

const STATUS_LABELS: Record<ToolStatus, string> = {
  CREATED: 'Đã tạo',
  PENDING_APPROVAL: 'Đang chờ xác nhận',
  QUEUED: 'Đang xếp hàng',
  RUNNING: 'Đang thực hiện',
  SUCCEEDED: 'Thành công',
  FAILED: 'Thất bại',
  DENIED: 'Đã từ chối',
  EXPIRED: 'Quá thời gian',
  CANCELLED: 'Đã hủy',
  UNCERTAIN: 'Chưa xác định kết quả',
};

@Component({
  selector: 'jarvis-execution-card',
  imports: [DatePipe, JsonPipe, JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <article class="exec-card" [attr.data-tool-status]="request().status" [attr.data-state]="request().status">
      <header class="exec-head">
        <div class="exec-title">
          <span class="exec-icon" aria-hidden="true">
            <jarvis-icon [name]="toolIcon()" [size]="16" />
          </span>
          <div class="exec-meta">
            <strong>{{ title() }}</strong>
            <span class="exec-device">{{ request().deviceName }} · {{ request().createdAt | date:'HH:mm:ss dd/MM' }}</span>
          </div>
        </div>
        <span class="j-badge" [class]="statusClass()" [attr.data-state]="request().status">
          {{ statusLabel() }}
        </span>
      </header>

      @if (summaryLine()) {
        <p class="exec-summary">{{ summaryLine() }}</p>
      }

      <div class="exec-tags">
        @if (request().trusted) {
          <span class="j-badge violet">
            <jarvis-icon name="shield-check" [size]="12" />
            Đã thực hiện theo quyền tin cậy.
          </span>
        }
        @if (request().approval?.status === 'APPROVED') {
          <span class="j-badge info">Đã phê duyệt</span>
        }
        @if (processId(); as pid) {
          <span class="j-badge">PID {{ pid }}</span>
        }
      </div>

      @if (request().errorCode; as code) {
        <p class="exec-error" role="alert">
          <jarvis-icon name="alert" [size]="14" />
          <span>{{ describeError(code) }}</span>
        </p>
      }

      @if (request().status === 'UNCERTAIN') {
        <p class="exec-warn">{{ ui.uncertain }}</p>
      }

      @if (request().status === 'PENDING_APPROVAL') {
        <div class="exec-actions">
          <button class="j-btn sm" type="button" (click)="review.emit(request())">
            <jarvis-icon name="shield" [size]="14" />
            {{ ui.review }}
          </button>
        </div>
      }

      @if (showRawOutput() && request().execution?.output; as output) {
        @if (request().toolCode !== 'open_application') {
          <details class="exec-raw">
            <summary>{{ ui.result }}</summary>
            <pre>{{ output | json }}</pre>
          </details>
        }
      }
    </article>
  `,
  styles: `
    .exec-card {
      display: grid;
      gap: 0.55rem;
      padding: 0.85rem 1rem;
      border: 1px solid var(--border-default);
      border-radius: var(--radius-md);
      background: rgba(10, 17, 29, 0.86);
    }

    .exec-card[data-tool-status='PENDING_APPROVAL'] {
      border-color: rgba(251, 191, 36, 0.35);
      background: rgba(251, 191, 36, 0.04);
    }

    .exec-card[data-tool-status='RUNNING'],
    .exec-card[data-tool-status='QUEUED'] {
      border-color: rgba(56, 189, 248, 0.36);
    }

    .exec-card[data-tool-status='SUCCEEDED'] {
      border-color: rgba(52, 211, 153, 0.28);
    }

    .exec-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
      flex-wrap: wrap;
    }

    .exec-title {
      display: flex;
      align-items: center;
      gap: 0.6rem;
      min-width: 0;
    }

    .exec-icon {
      width: 30px;
      height: 30px;
      display: grid;
      place-items: center;
      border-radius: var(--radius-sm);
      background: var(--surface-2);
      border: 1px solid var(--border-subtle);
      color: var(--accent-primary);
      flex-shrink: 0;
    }

    .exec-meta {
      display: grid;
      min-width: 0;
    }

    .exec-meta strong {
      font-size: var(--text-sm);
      font-weight: 600;
      color: var(--text-primary);
      overflow-wrap: anywhere;
    }

    .exec-device {
      font-size: var(--text-xs);
      color: var(--text-muted);
    }

    .exec-summary {
      margin: 0;
      font-size: var(--text-sm);
      color: var(--text-secondary);
      overflow-wrap: anywhere;
    }

    .exec-tags {
      display: flex;
      flex-wrap: wrap;
      gap: 0.4rem;
    }

    .exec-error {
      margin: 0;
      display: flex;
      align-items: flex-start;
      gap: 0.4rem;
      color: #fca5a5;
      font-size: var(--text-xs);
    }

    .exec-warn {
      margin: 0;
      color: var(--warning);
      font-size: var(--text-xs);
    }

    .exec-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      margin-top: 0.15rem;
    }

    .exec-raw {
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .exec-raw summary {
      cursor: pointer;
      color: var(--accent-primary);
    }

    .exec-raw pre {
      margin: 0.5rem 0 0;
      padding: 0.7rem;
      border-radius: var(--radius-sm);
      background: var(--surface-input);
      border: 1px solid var(--border-subtle);
      font-family: var(--font-mono);
      font-size: var(--text-xs);
      white-space: pre-wrap;
      overflow-wrap: anywhere;
      max-height: 14rem;
      overflow: auto;
    }
  `,
})
export class ExecutionCard {
  readonly request = input.required<ToolRequest>();
  readonly showRawOutput = input(true);
  readonly review = output<ToolRequest>();

  readonly ui = toolsVi;
  readonly describeError = toolError;

  readonly title = computed(() => toolName(this.request()));
  readonly statusLabel = computed(() => STATUS_LABELS[this.request().status] ?? this.request().status);

  readonly statusClass = computed(() => {
    switch (this.request().status) {
      case 'SUCCEEDED':
        return 'success';
      case 'RUNNING':
      case 'QUEUED':
        return 'info';
      case 'PENDING_APPROVAL':
      case 'UNCERTAIN':
      case 'EXPIRED':
        return 'warning';
      case 'FAILED':
      case 'DENIED':
      case 'CANCELLED':
        return 'danger';
      default:
        return '';
    }
  });

  readonly toolIcon = computed<JarvisIconName>(() => {
    const code = this.request().toolCode;
    if (code === 'open_application') return 'app';
    if (code.startsWith('browser_')) return 'globe';
    if (code.includes('volume') || code.includes('mute')) return 'volume';
    if (code.includes('disk')) return 'disk';
    if (code.includes('battery')) return 'battery';
    if (code.includes('metrics')) return 'cpu';
    return 'folder';
  });

  readonly processId = computed(() => {
    const pid = this.request().execution?.output?.['processId'];
    return typeof pid === 'number' || typeof pid === 'string' ? pid : null;
  });

  readonly summaryLine = computed(() => {
    const req = this.request();
    if (req.application) {
      return `${req.application.name} (${req.application.target})`;
    }
    const entries = Object.entries(req.arguments ?? {});
    if (!entries.length) return '';
    return entries.map(([k, v]) => `${fieldLabel(k)}: ${fieldValue(v)}`).join(' · ');
  });
}

