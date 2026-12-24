import { AfterViewInit, Directive, ElementRef, inject, OnDestroy, output } from '@angular/core';

/** Native dialogs keep focus and keyboard input out of the composer while a sheet is open. */
@Directive({
  selector: 'dialog[nexaSheet]',
  host: {
    '(cancel)': 'dismiss($event)',
    '(click)': 'onBackdrop($event)',
  },
})
export class NexaSheet implements AfterViewInit, OnDestroy {
  private readonly dialog = inject<ElementRef<HTMLDialogElement>>(ElementRef).nativeElement;
  readonly dismissSheet = output<void>();

  ngAfterViewInit(): void { this.dialog.showModal(); }
  ngOnDestroy(): void { this.dialog.close(); }

  dismiss(event: Event): void {
    event.preventDefault();
    this.dismissSheet.emit();
  }

  onBackdrop(event: MouseEvent): void {
    if (event.target !== this.dialog) return;
    const rect = this.dialog.getBoundingClientRect();
    if (event.clientX < rect.left || event.clientX > rect.right ||
        event.clientY < rect.top || event.clientY > rect.bottom) this.dismiss(event);
  }
}
