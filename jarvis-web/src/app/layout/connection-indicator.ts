import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

import type { ConnectionStatusView } from '../core/navigation/connection-status';
import { JarvisIcon } from '../shared/icon';

@Component({
  selector: 'nexa-connection-indicator',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (compact()) {
      <div
        class="rail-conn"
        [title]="status().label + ' — ' + status().detail"
        [attr.aria-label]="status().label">
        <span class="status-dot" [attr.data-tone]="status().tone" aria-hidden="true"></span>
        @if (status().showRetry) {
          <button
            type="button"
            class="nx-icon-btn retry-icon-btn"
            (click)="retry.emit()"
            aria-label="Thử lại ngay"
            title="Thử lại ngay">
            <jarvis-icon name="refresh" [size]="14" />
          </button>
        }
      </div>
    } @else {
      <div
        class="conn-indicator"
        [attr.data-tone]="status().tone"
        [title]="status().detail"
        role="status"
        aria-live="polite">
        <span class="status-dot" [attr.data-tone]="status().tone" aria-hidden="true"></span>
        <span class="conn-label">{{ status().label }}</span>
        @if (status().showRetry) {
          <button
            type="button"
            class="conn-retry-btn"
            (click)="retry.emit()">
            Thử lại ngay
          </button>
        }
      </div>
    }
  `,
  styles: `
    :host {
      display: block;
      min-width: 0;
    }

    .rail-conn {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--nx-space-1);
      padding-top: var(--nx-space-1);
    }

    .retry-icon-btn {
      width: 28px;
      height: 28px;
      color: var(--nx-danger);
    }

    .conn-indicator {
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
      padding: 5px var(--nx-space-2);
      border-radius: var(--nx-radius-md);
      background: var(--nx-bg-subtle);
      border: 1px solid var(--nx-border-subtle);
      font-size: var(--nx-text-xs);
      color: var(--nx-text);
      min-width: 0;
    }

    .conn-label {
      flex: 1;
      min-width: 0;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .status-dot {
      width: 8px;
      height: 8px;
      border-radius: 9999px;
      flex-shrink: 0;
      background: var(--nx-muted);
    }

    .status-dot[data-tone='ok'] {
      background: var(--nx-ok);
    }

    .status-dot[data-tone='warn'] {
      background: var(--nx-warn);
    }

    .status-dot[data-tone='danger'] {
      background: var(--nx-danger);
    }

    .conn-retry-btn {
      border: 1px solid var(--nx-border);
      border-radius: var(--nx-radius-sm);
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
      padding: 2px var(--nx-space-2);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-xs);
      font-weight: 600;
      cursor: pointer;
      flex-shrink: 0;
    }

    .conn-retry-btn:focus-visible {
      outline: var(--nx-focus);
      outline-offset: 2px;
    }

    @media (forced-colors: active) {
      .conn-indicator,
      .conn-retry-btn {
        border-color: CanvasText;
      }
    }
  `,
})
export class NexaConnectionIndicatorComponent {
  readonly compact = input<boolean>(false);
  readonly status = input.required<ConnectionStatusView>();
  readonly retry = output<void>();
}
