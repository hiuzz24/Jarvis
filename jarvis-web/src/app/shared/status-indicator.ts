import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { LiveStatus } from '../core/models/health';

type Status =
  | LiveStatus
  | 'NOT CONNECTED'
  | 'NOT CONFIGURED'
  | 'ONLINE'
  | 'OFFLINE'
  | 'REVOKED'
  | 'READY';

@Component({
  selector: 'jarvis-status',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: '<span [attr.data-status]="value()">{{ value() }}</span>',
  styles: `
    span {
      display: inline-flex;
      align-items: center;
      gap: 0.45rem;
      padding: 0.22rem 0.62rem;
      border-radius: var(--radius-pill);
      border: 1px solid var(--border-subtle);
      background: var(--surface-2);
      color: var(--text-secondary);
      font: 600 0.72rem/1.2 var(--font-mono);
      letter-spacing: 0.05em;
      white-space: nowrap;
    }

    span::before {
      content: '';
      width: 0.44rem;
      height: 0.44rem;
      border-radius: 50%;
      background: currentColor;
      opacity: 0.6;
    }

    [data-status='UP'],
    [data-status='ONLINE'],
    [data-status='READY'] {
      border-color: rgba(52, 211, 153, 0.34);
      background: var(--success-soft);
      color: var(--success);
    }

    [data-status='UP']::before,
    [data-status='ONLINE']::before,
    [data-status='READY']::before {
      opacity: 1;
      box-shadow: 0 0 8px currentColor;
    }

    [data-status='CHECKING'] {
      border-color: rgba(56, 189, 248, 0.3);
      background: var(--accent-primary-soft);
      color: var(--accent-primary);
    }

    [data-status='DOWN'],
    [data-status='UNAVAILABLE'],
    [data-status='OFFLINE'] {
      border-color: rgba(251, 191, 36, 0.34);
      background: var(--warning-soft);
      color: var(--warning);
    }

    [data-status='REVOKED'] {
      border-color: rgba(248, 113, 113, 0.35);
      background: var(--danger-soft);
      color: var(--danger);
    }
  `,
})
export class StatusIndicator {
  readonly value = input.required<Status>();
}
