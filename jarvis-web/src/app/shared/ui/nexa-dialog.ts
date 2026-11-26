import { ChangeDetectionStrategy, Component, ElementRef, input, output, viewChild } from '@angular/core';

@Component({
  selector: 'nexa-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dialog
      #dlg
      class="j-dialog nx-dialog"
      [attr.aria-label]="ariaLabel()"
      (cancel)="closed.emit()">
      <ng-content />
    </dialog>
  `,
  styles: `
    .nx-dialog {
      display: grid;
      gap: 1rem;
    }

    .nx-dialog:not([open]) {
      display: none;
    }
  `,
})
export class NexaDialogComponent {
  readonly ariaLabel = input('Hộp thoại NEXA');
  readonly closed = output<void>();
  private readonly dlg = viewChild.required<ElementRef<HTMLDialogElement>>('dlg');

  showModal(): void {
    const el = this.dlg().nativeElement;
    if (!el.open) el.showModal();
  }

  close(): void {
    const el = this.dlg().nativeElement;
    if (el.open) el.close();
  }
}
