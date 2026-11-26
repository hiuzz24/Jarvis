import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { JarvisIcon } from '../icon';

@Component({
  selector: 'nexa-drawer',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (open()) {
      <div class="drawer-backdrop" (click)="close.emit()" aria-hidden="true"></div>
      <aside
        class="nx-drawer nx-glass"
        role="dialog"
        aria-modal="true"
        [attr.aria-label]="title()">
        <header class="drawer-head">
          <span class="drawer-title">{{ title() }}</span>
          <button
            type="button"
            class="nx-icon-btn"
            (click)="close.emit()"
            aria-label="Đóng">
            <jarvis-icon name="x" [size]="16" />
          </button>
        </header>
        <div class="drawer-body">
          <ng-content />
        </div>
      </aside>
    }
  `,
  styles: `
    .drawer-backdrop {
      position: fixed;
      inset: 0;
      z-index: 44;
      background: rgba(6, 7, 11, 0.34);
      backdrop-filter: none;
    }

    .nx-drawer {
      position: fixed;
      left: 0;
      top: 0;
      bottom: 0;
      width: min(360px, 92vw);
      z-index: 45;
      display: flex;
      flex-direction: column;
      background: rgba(11, 13, 19, 0.96);
      border-right: 1px solid var(--nx-border);
      box-shadow: 24px 0 48px rgba(0, 0, 0, 0.68);
    }

    .drawer-head {
      height: 56px;
      padding: 0 1rem;
      display: flex;
      align-items: center;
      justify-content: space-between;
      border-bottom: 1px solid var(--nx-border-faint);
      flex-shrink: 0;
    }

    .drawer-title {
      font-family: var(--nx-font-display);
      font-size: 0.75rem;
      font-weight: 600;
      letter-spacing: 0.08em;
      text-transform: uppercase;
      color: var(--nx-text);
    }

    .drawer-body {
      flex: 1;
      min-height: 0;
      display: flex;
      flex-direction: column;
    }
  `,
})
export class NexaDrawerComponent {
  readonly open = input(false);
  readonly title = input('Lịch sử');
  readonly close = output<void>();
}
