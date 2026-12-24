import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

import { LiveStatus } from '../core/models/health';

type Status =
  | LiveStatus
  | 'NOT CONNECTED'
  | 'NOT CONFIGURED'
  | 'ONLINE'
  | 'OFFLINE'
  | 'REVOKED'
  | 'READY';

const STATUS_LABELS: Record<Status, string> = {
  UP: 'Hoạt động',
  DOWN: 'Ngừng hoạt động',
  CHECKING: 'Đang kiểm tra',
  ONLINE: 'Trực tuyến',
  OFFLINE: 'Ngoại tuyến',
  UNAVAILABLE: 'Không khả dụng',
  REVOKED: 'Đã thu hồi',
  READY: 'Sẵn sàng',
  'NOT CONNECTED': 'Chưa kết nối',
  'NOT CONFIGURED': 'Chưa cấu hình',
};

@Component({
  selector: 'jarvis-status',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: '<span [attr.data-status]="value()">{{ label() }}</span>',
  styles: `
    span {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 2px var(--nx-space-2);
      border-radius: 9999px;
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-control-bg);
      color: var(--nx-muted);
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-xs);
      font-weight: 600;
      line-height: 1.4;
      white-space: nowrap;
    }

    span::before {
      content: '';
      width: 6px;
      height: 6px;
      border-radius: 9999px;
      background: currentColor;
      opacity: 0.7;
    }

    [data-status='UP'],
    [data-status='ONLINE'],
    [data-status='READY'] {
      border-color: transparent;
      background: var(--nx-ok-subtle);
      color: var(--nx-ok);
    }

    [data-status='UP']::before,
    [data-status='ONLINE']::before,
    [data-status='READY']::before {
      opacity: 1;
    }

    [data-status='CHECKING'] {
      border-color: transparent;
      background: var(--nx-info-subtle);
      color: var(--nx-info);
    }

    [data-status='DOWN'],
    [data-status='UNAVAILABLE'],
    [data-status='OFFLINE'] {
      border-color: transparent;
      background: var(--nx-warn-subtle);
      color: var(--nx-warn);
    }

    [data-status='REVOKED'] {
      border-color: transparent;
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
    }

    @media (forced-colors: active) {
      span {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class StatusIndicator {
  readonly value = input.required<Status>();
  readonly label = computed(() => STATUS_LABELS[this.value()] ?? this.value());
}
