import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { JarvisIcon, JarvisIconName } from './icon';

@Component({
  selector: 'jarvis-empty-state',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="empty-box">
      <div class="icon-ring">
        <jarvis-icon [name]="icon()" [size]="22" />
      </div>
      <h3>{{ title() }}</h3>
      @if (description()) {
        <p>{{ description() }}</p>
      }
      <ng-content />
    </div>
  `,
  styles: `
    .empty-box {
      display: grid;
      justify-items: center;
      text-align: center;
      gap: 0.5rem;
      padding: 2rem 1.25rem;
      border: 1px dashed var(--border-default);
      border-radius: var(--radius-lg);
      background: rgba(14, 22, 36, 0.48);
    }

    .icon-ring {
      width: 44px;
      height: 44px;
      display: grid;
      place-items: center;
      border-radius: 50%;
      background: var(--surface-2);
      color: var(--accent-primary);
      border: 1px solid var(--border-subtle);
      margin-bottom: 0.25rem;
    }

    h3 {
      margin: 0;
      font-size: var(--text-base);
      font-weight: 600;
      color: var(--text-primary);
    }

    p {
      margin: 0;
      max-width: 34ch;
      font-size: var(--text-sm);
      color: var(--text-secondary);
    }
  `,
})
export class EmptyState {
  readonly icon = input<JarvisIconName>('info');
  readonly title = input.required<string>();
  readonly description = input('');
}

