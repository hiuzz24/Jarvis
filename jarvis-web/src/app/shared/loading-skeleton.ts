import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

@Component({
  selector: 'jarvis-loading-skeleton',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="skeleton-stack" role="status" [attr.aria-label]="label()">
      @for (row of rowsArray(); track row) {
        <div class="j-skeleton" [style.height.px]="rowHeight()"></div>
      }
    </div>
  `,
  styles: `
    .skeleton-stack {
      display: grid;
      gap: 0.65rem;
    }
  `,
})
export class LoadingSkeleton {
  readonly rows = input(3);
  readonly rowHeight = input(52);
  readonly label = input('Đang tải dữ liệu…');
  readonly rowsArray = computed(() => Array.from({ length: this.rows() }, (_, i) => i));
}

