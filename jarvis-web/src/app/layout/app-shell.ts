import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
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
  private readonly _state = inject(WorkspaceState);
}
