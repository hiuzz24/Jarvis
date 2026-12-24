import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

@Component({
  selector: 'nexa-settings-row',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="settings-row">
      <div class="row-copy">
        <div class="row-title-line">
          <span class="row-title">{{ title() }}</span>
          @if (badge()) {
            <span class="j-badge" [class]="badgeTone()">{{ badge() }}</span>
          }
        </div>
        @if (description()) {
          <p class="row-desc">{{ description() }}</p>
        }
      </div>
      <div class="row-control">
        <ng-content />
      </div>
    </div>
  `,
  styles: `
    :host {
      display: block;
    }

    .settings-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--nx-space-4);
      padding: var(--nx-space-3) 0;
      border-bottom: 1px solid var(--nx-border-subtle);
      flex-wrap: wrap;
    }

    .row-copy {
      flex: 1;
      min-width: min(200px, 100%);
      display: grid;
      gap: var(--nx-space-1);
    }

    .row-title-line {
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
      flex-wrap: wrap;
    }

    .row-title {
      font-size: var(--nx-text-md);
      font-weight: 500;
      color: var(--nx-text-strong);
    }

    .row-desc {
      margin: 0;
      font-size: var(--nx-text-sm);
      line-height: 1.5;
      color: var(--nx-muted);
    }

    .row-control {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
      min-width: 0;
      max-width: 100%;
    }
  `,
})
export class NexaSettingsRowComponent {
  readonly title = input.required<string>();
  readonly description = input('');
  readonly badge = input('');
  readonly badgeTone = input('');
}

@Component({
  selector: 'nexa-switch',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <label class="nx-switch">
      <input
        type="checkbox"
        [checked]="checked()"
        [disabled]="disabled()"
        [attr.aria-label]="ariaLabel()"
        (change)="checkedChange.emit($any($event.target).checked)" />
      <span class="nx-switch-track" aria-hidden="true"></span>
    </label>
  `,
})
export class NexaSwitchComponent {
  readonly checked = input(false);
  readonly disabled = input(false);
  readonly ariaLabel = input('Bật tắt tùy chọn');
  readonly checkedChange = output<boolean>();
}
