import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

import { JarvisIcon } from './icon';

@Component({
  selector: 'jarvis-error-state',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="error-box" role="alert">
      <jarvis-icon name="alert" [size]="18" />
      <div class="content">
        @if (title()) {
          <strong>{{ title() }}</strong>
        }
        <span>{{ message() }}</span>
      </div>
      @if (retryable()) {
        <button type="button" class="j-btn secondary sm" (click)="retry.emit()">Thử lại</button>
      }
    </div>
  `,
  styles: `
    .error-box {
      display: flex;
      align-items: center;
      gap: 0.75rem;
      padding: 0.8rem 1rem;
      border: 1px solid rgba(248, 113, 113, 0.34);
      border-radius: var(--radius-md);
      background: var(--danger-soft);
      color: #fecaca;
      font-size: var(--text-sm);
    }

    .content {
      flex: 1;
      display: grid;
      gap: 0.15rem;
      min-width: 0;
      overflow-wrap: anywhere;
    }

    strong {
      font-size: var(--text-sm);
      color: #fee2e2;
    }
  `,
})
export class ErrorState {
  readonly title = input('');
  readonly message = input.required<string>();
  readonly retryable = input(false);
  readonly retry = output<void>();
}

