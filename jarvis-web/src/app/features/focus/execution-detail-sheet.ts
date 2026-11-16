import { ChangeDetectionStrategy, Component, effect, ElementRef, input, output, viewChild } from '@angular/core';

import { ToolRequest } from '../../core/models/tool';
import { ExecutionCard } from '../../shared/execution-card';
import { JarvisIcon } from '../../shared/icon';

@Component({
  selector: 'jarvis-execution-detail-sheet',
  imports: [ExecutionCard, JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dialog #sheet class="j-dialog detail-sheet" aria-labelledby="detail-sheet-title" (close)="onDialogClose()">
      <header class="sheet-head">
        <div>
          <h2 id="detail-sheet-title">Chi tiết thực thi</h2>
          <p>Dữ liệu trả về từ Windows Agent</p>
        </div>
        <button type="button" class="sheet-close" (click)="closeSheet()" aria-label="Đóng chi tiết">
          <jarvis-icon name="x" [size]="18" />
        </button>
      </header>

      @if (request(); as req) {
        <jarvis-execution-card [request]="req" [showRawOutput]="true" (review)="requestApproval.emit(req)" />
      }
    </dialog>
  `,
  styles: `
    .detail-sheet {
      width: min(560px, calc(100vw - 2rem));
      display: grid;
      gap: 1rem;
    }

    .detail-sheet:not([open]) {
      display: none;
    }

    .sheet-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: 0.75rem;
    }

    .sheet-head h2 {
      margin: 0;
      font-size: var(--text-lg);
      font-weight: 650;
      color: var(--text-primary);
    }

    .sheet-head p {
      margin: 0.15rem 0 0;
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .sheet-close {
      width: 32px;
      height: 32px;
      display: grid;
      place-items: center;
      border-radius: var(--radius-sm);
      border: 1px solid var(--border-subtle);
      background: transparent;
      color: var(--text-secondary);
      cursor: pointer;
    }

    .sheet-close:hover {
      background: var(--surface-2);
      color: var(--text-primary);
    }
  `,
})
export class ExecutionDetailSheet {
  readonly open = input(false);
  readonly request = input<ToolRequest | null>(null);
  readonly closed = output<void>();
  readonly requestApproval = output<ToolRequest>();

  private readonly sheet = viewChild.required<ElementRef<HTMLDialogElement>>('sheet');

  constructor() {
    effect(() => {
      const dialog = this.sheet().nativeElement;
      if (this.open() && this.request()) {
        if (!dialog.open) dialog.showModal();
      } else if (dialog.open) {
        dialog.close();
      }
    });
  }

  closeSheet(): void {
    const dialog = this.sheet().nativeElement;
    if (dialog.open) dialog.close();
  }

  onDialogClose(): void {
    if (this.open()) this.closed.emit();
  }
}

