import { ChangeDetectionStrategy, Component } from '@angular/core';
import { Dashboard } from '../dashboard/dashboard';

/**
 * Unified Workspace Mode wrapper preserved on /chat route so existing deep-links
 * and E2E navigation land directly in the same minimal Workspace experience.
 */
@Component({
  selector: 'jarvis-chat',
  imports: [Dashboard],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<jarvis-dashboard />`,
  styles: `:host { display: flex; flex: 1; min-height: 0; width: 100%; }`,
})
export class Chat {}
