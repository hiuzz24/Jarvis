import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { ConnectionStatusView } from '../core/navigation/connection-status';
import { JarvisIcon } from '../shared/icon';
import { NexaConnectionIndicatorComponent } from './connection-indicator';

@Component({
  selector: 'nexa-owner-header',
  imports: [JarvisIcon, RouterLink, NexaConnectionIndicatorComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header aria-label="Menu phiên NEXA">
      <nexa-connection-indicator [compact]="true" [status]="connectionStatus()" (retry)="retryFeed.emit()" />
      <span class="session-title">{{ settingsSection() ? 'Cài đặt' : historyOpen() ? 'Các phiên' : 'Phiên hiện tại' }}</span>
      <button class="close" type="button" aria-label="Thu gọn bảng hội thoại" title="Đóng menu" (click)="collapse.emit()"><jarvis-icon name="x" [size]="15" /></button>
    </header>
    <nav aria-label="Các bảng NEXA">
      <button type="button" [attr.aria-current]="!historyOpen() && !settingsSection() ? 'page' : null" (click)="openChat.emit()">Nhật ký</button>
      <button type="button" id="history-drawer-btn" [attr.aria-current]="historyOpen() ? 'page' : null" (click)="openHistory.emit()">Các phiên</button>
      <a id="open-settings-btn" routerLink="/settings/chung" (click)="closeHistory.emit()" [attr.aria-current]="settingsSection() ? 'page' : null">Cài đặt</a>
      @if (pending()) {<button type="button" class="pending" (click)="openChat.emit()">{{pending()}} chờ duyệt</button>}
    </nav>
  `,
  styles: `
    :host { display:block; flex:none; }
    header { display:flex; align-items:center; justify-content:space-between; gap:12px; padding:14px 16px 5px 20px; }
    .session-title { font:500 12px/20px var(--nx-font-sans); color:var(--nx-muted); }
    button,a { appearance:none; border:0; background:none; color:var(--nx-muted); cursor:pointer; text-decoration:none; font:400 12px/20px var(--nx-font-sans); }
    .close { width:26px; height:26px; display:grid; place-items:center; border-radius:50%; }
    nav { display:flex; align-items:center; gap:4px; padding:3px 14px 12px; }
    nav button,nav a { padding:5px 9px; border-radius:8px; }
    [aria-current],button:hover,a:hover { background:var(--nx-control-bg); color:var(--nx-text-strong); }
    .pending { margin-left:auto; color:var(--nx-danger); }
    button:focus-visible,a:focus-visible { outline:2px solid currentColor; outline-offset:2px; }
  `,
})
export class NexaOwnerHeaderComponent {
  readonly historyOpen = input(false);
  readonly title = input.required<string>();
  readonly connectionStatus = input.required<ConnectionStatusView>();
  readonly settingsSection = input('');
  readonly pending = input(0);
  readonly collapse = output<void>();
  readonly openChat = output<void>();
  readonly closeHistory = output<void>();
  readonly openHistory = output<void>();
  readonly retryFeed = output<void>();
}
