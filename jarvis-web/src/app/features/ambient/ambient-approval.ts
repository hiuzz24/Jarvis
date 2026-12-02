import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  input,
  OnDestroy,
  output,
  signal,
} from '@angular/core';

import {
  describeApprovalIntent,
  formatApprovalCountdown,
} from '../../core/chat/approval-dock-model';
import type { ToolRequest } from '../../core/models/tool';
import { formatAmbientApprovalMeta } from './ambient-model';

@Component({
  selector: 'nexa-ambient-approval',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (mode() === 'cloud_consent') {
      <p class="surface-copy line-clamp-2" data-ambient-drag-zone>
        @if (transcript()) {
          “{{ transcript() }}”
        } @else {
          Nội dung đã sẵn sàng gửi AI.
        }
      </p>
      <p class="surface-sub line-clamp-1" data-ambient-drag-zone>
        {{ consentNotice() || 'Cần xác nhận Cloud AI trước khi gửi.' }}
      </p>
      <div class="surface-actions" data-no-ambient-drag (mousedown)="$event.stopPropagation()">
        <button
          type="button"
          class="j-btn ghost sm"
          (click)="cancelConsent.emit()"
          [disabled]="busy()">
          Hủy
        </button>
        <button
          type="button"
          class="j-btn sm"
          (click)="confirmConsent.emit()"
          [disabled]="busy()">
          Đồng ý gửi Cloud AI
        </button>
      </div>
    } @else if (request(); as req) {
      <p class="surface-copy line-clamp-2" data-ambient-drag-zone>{{ intentText() }}</p>
      <p
        class="approval-meta line-clamp-1"
        data-ambient-drag-zone
        [class.is-urgent]="countdown().urgent">
        {{ metaText() }}
      </p>
      @if (actionError()) {
        <p class="surface-err line-clamp-1" role="alert">{{ actionError() }}</p>
      }
      <div class="surface-actions" data-no-ambient-drag (mousedown)="$event.stopPropagation()">
        <button
          type="button"
          class="j-btn ghost sm"
          (click)="decide.emit({ approvalId: req.approval!.id, allow: false })"
          [disabled]="busy() || !req.approval?.id">
          Từ chối
        </button>
        <button
          type="button"
          class="j-btn sm"
          (click)="decide.emit({ approvalId: req.approval!.id, allow: true })"
          [disabled]="busy() || !req.approval?.id">
          Cho phép
        </button>
      </div>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--nx-space-1);
      min-width: 0;
    }

    .surface-copy {
      margin: 0;
      font-size: var(--nx-text-sm);
      line-height: 1.36;
      font-weight: 500;
      color: var(--nx-text-strong);
      overflow-wrap: anywhere;
    }

    .surface-sub,
    .approval-meta {
      margin: 0;
      font-size: var(--nx-text-xs);
      line-height: 1.3;
      color: var(--nx-muted);
    }

    .approval-meta.is-urgent {
      color: var(--nx-warn);
      font-weight: 500;
    }

    .surface-err {
      margin: 0;
      font-size: var(--nx-text-xs);
      color: var(--nx-danger);
    }

    .surface-actions {
      display: flex;
      justify-content: flex-end;
      align-items: center;
      gap: var(--nx-space-2);
      padding-top: 2px;
    }

    .line-clamp-1 {
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .line-clamp-2 {
      display: -webkit-box;
      -webkit-box-orient: vertical;
      -webkit-line-clamp: 2;
      overflow: hidden;
    }
  `,
})
export class AmbientApprovalComponent implements OnDestroy {
  readonly mode = input.required<'waiting_approval' | 'cloud_consent'>();
  readonly request = input<ToolRequest | null>(null);
  readonly queueCount = input<number>(1);
  readonly transcript = input<string>('');
  readonly consentNotice = input<string>('');
  readonly actionError = input<string>('');
  readonly busy = input<boolean>(false);

  readonly decide = output<{ readonly approvalId: string; readonly allow: boolean }>();
  readonly cancelConsent = output<void>();
  readonly confirmConsent = output<void>();

  private readonly nowMs = signal(Date.now());
  private ticker: ReturnType<typeof setInterval> | null = null;

  readonly countdown = computed(() =>
    formatApprovalCountdown(this.request()?.approval?.expiresAt, this.nowMs()),
  );

  readonly intentText = computed(() => {
    const req = this.request();
    return req ? describeApprovalIntent(req) : '';
  });

  readonly metaText = computed(() => {
    const req = this.request();
    if (!req) return '';
    return formatAmbientApprovalMeta({
      deviceName: req.deviceName,
      riskLevel: req.riskLevel,
      countdownLabel: this.countdown().label,
      queueCount: this.queueCount(),
    });
  });

  constructor() {
    effect(() => {
      const hasDeadline =
        this.mode() === 'waiting_approval' && !!this.request()?.approval?.expiresAt;
      if (!hasDeadline) {
        this.clearTicker();
        return;
      }
      this.nowMs.set(Date.now());
      if (!this.ticker && typeof setInterval !== 'undefined') {
        this.ticker = setInterval(() => this.nowMs.set(Date.now()), 1000);
      }
    });
  }

  ngOnDestroy(): void {
    this.clearTicker();
  }

  private clearTicker(): void {
    if (this.ticker) {
      clearInterval(this.ticker);
      this.ticker = null;
    }
  }
}
