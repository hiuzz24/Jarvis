import { ChangeDetectionStrategy, Component, HostListener, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';

import { WorkspaceState } from '../core/services/workspace-state';

@Component({
  selector: 'jarvis-root',
  imports: [RouterOutlet],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: '<router-outlet />',
})
export class AppShell {
  // Eagerly initializes theme & reduced-motion root attributes before child routes load
  private readonly state = inject(WorkspaceState);

  @HostListener('document:keydown', ['$event'])
  authKey(event: KeyboardEvent): void {
    if (event.key !== 'Escape' || event.defaultPrevented || event.isComposing || event.keyCode === 229 ||
        !this.state.trayHost || this.state.owner() || !document.querySelector('jarvis-owner-form')) return;
    event.preventDefault();
    this.state.hideAmbientWindow();
  }

  constructor() {
    if (this.state.overlayHost) document.documentElement.dataset['surface'] = 'overlay';
    else if (this.state.orbHost) document.documentElement.dataset['surface'] = 'ambient';
  }
}
