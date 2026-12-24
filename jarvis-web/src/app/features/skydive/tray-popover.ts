import { ChangeDetectionStrategy, Component, HostListener, inject } from '@angular/core';
import { WorkspaceState } from '../../core/services/workspace-state';
import { CursorSpeed, DockPosition } from '../../core/skydive/skydive-model';

/**
 * Minimal 292px System Tray settings popover with strictly 4 controls.
 * No tabs, no scrollbars, no legacy 36-page settings hierarchy.
 */
@Component({
  selector: 'nexa-tray-popover',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="tray-popover" role="dialog" aria-label="Cài đặt nhanh NEXA">
      <div class="popover-header">
        <span class="brand-wrap">
          <span
            class="status-dot"
            [class.online]="state.feed.connected() && state.deviceOnline()"
            [class.server-only]="state.feed.connected() && !state.deviceOnline()"
            [title]="state.feed.connected() && state.deviceOnline() ? 'Đã kết nối' : state.feed.connected() ? 'Agent ngoại tuyến' : 'Mất kết nối máy chủ'"></span>
          <span class="brand">NEXA</span>
        </span>
        <span class="shortcut">Ctrl + Space</span>
      </div>

      <!-- 1. Vị trí thanh nổi -->
      <div class="row">
        <span class="label">Vị trí thanh nổi</span>
        <div class="seg" role="radiogroup" aria-label="Vị trí thanh nổi">
          @for (opt of positions; track opt.value) {
            <button
              type="button"
              class="seg-btn"
              [class.active]="state.dockPosition() === opt.value"
              (click)="setPosition(opt.value)">
              {{ opt.label }}
            </button>
          }
        </div>
      </div>

      <!-- 2. Tốc độ con trỏ ảo -->
      <div class="row">
        <span class="label">Tốc độ con trỏ ảo</span>
        <div class="seg" role="radiogroup" aria-label="Tốc độ con trỏ ảo">
          @for (opt of speeds; track opt.value) {
            <button
              type="button"
              class="seg-btn"
              [class.active]="state.cursorSpeed() === opt.value"
              (click)="setSpeed(opt.value)">
              {{ opt.label }}
            </button>
          }
        </div>
      </div>

      <!-- 3. Nghe nền cục bộ (Local VAD) -->
      <div class="row">
        <span class="label">Nghe nền cục bộ</span>
        <button
          type="button"
          role="switch"
          [disabled]="state.localVadPending()"
          [attr.aria-checked]="state.localVadEnabled()"
          class="win-toggle"
          [class.on]="state.localVadEnabled()"
          (click)="toggleVad()">
          <span class="thumb"></span>
        </button>
      </div>

      <!-- 4. Chạy nền không cướp focus -->
      <div class="row">
        <span class="label">Chạy nền không cướp focus</span>
        <button
          type="button"
          role="switch"
          [disabled]="state.executionModePending()"
          [attr.aria-checked]="state.backgroundNoFocus()"
          class="win-toggle"
          [class.on]="state.backgroundNoFocus()"
          (click)="toggleBgNoFocus()">
          <span class="thumb"></span>
        </button>
      </div>

      @if (state.trayError()) {
        <p class="tray-error" role="alert">{{ state.trayError() }}</p>
      }
    </div>
  `,
  styles: `
    :host {
      display: block;
      background: transparent;
      padding: 4px;
    }
    @keyframes fadeSlideUp {
      from { opacity: 0; transform: translateY(6px) scale(0.98); }
      to { opacity: 1; transform: translateY(0) scale(1); }
    }
    .tray-popover {
      width: 284px;
      border-radius: 16px;
      padding: 14px;
      background: rgba(255, 255, 255, 0.92);
      backdrop-filter: blur(28px) saturate(180%);
      -webkit-backdrop-filter: blur(28px) saturate(180%);
      border: 1px solid rgba(0, 0, 0, 0.08);
      box-shadow: 0 16px 42px rgba(15, 23, 42, 0.14);
      display: flex;
      flex-direction: column;
      gap: 13px;
      color: #1e293b;
      font-family: 'Segoe UI', 'Inter', -apple-system, sans-serif;
      animation: fadeSlideUp 0.18s cubic-bezier(0.22, 1, 0.36, 1);
      overflow: hidden;
      user-select: none;
    }
    .popover-header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding-bottom: 9px;
      border-bottom: 1px solid rgba(0, 0, 0, 0.07);
    }
    .brand-wrap {
      display: inline-flex;
      align-items: center;
      gap: 6px;
    }
    .status-dot {
      width: 6px;
      height: 6px;
      border-radius: 999px;
      background: #94a3b8;
      flex: none;
    }
    .status-dot.online { background: #10b981; }
    .status-dot.server-only { background: #f59e0b; }
    .tray-error {
      margin: 0;
      font-size: 11px;
      line-height: 1.35;
      color: #be123c;
    }
    .win-toggle:disabled {
      opacity: 0.55;
      cursor: wait;
    }
    .brand {
      font-size: 12px;
      font-weight: 600;
      color: #0f172a;
      letter-spacing: 0.02em;
    }
    .shortcut {
      font-size: 11px;
      color: #94a3b8;
      font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
    }
    .row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      font-size: 12px;
    }
    .label {
      color: #475569;
      white-space: nowrap;
    }
    .seg {
      display: flex;
      background: rgba(0, 0, 0, 0.05);
      border-radius: 8px;
      padding: 2px;
      gap: 1px;
    }
    .seg-btn {
      border: 0;
      background: transparent;
      color: #64748b;
      font-size: 11px;
      padding: 3px 8px;
      border-radius: 6px;
      cursor: pointer;
      transition: all 0.15s ease;
      white-space: nowrap;
    }
    .seg-btn:hover { color: #0f172a; }
    .seg-btn.active {
      background: #ffffff;
      color: #0f172a;
      font-weight: 500;
      box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
    }
    .win-toggle {
      width: 32px;
      height: 18px;
      border-radius: 999px;
      border: 0;
      background: #cbd5e1;
      padding: 2px;
      cursor: pointer;
      transition: background-color 0.2s ease;
      flex: none;
    }
    .win-toggle .thumb {
      display: block;
      width: 14px;
      height: 14px;
      border-radius: 999px;
      background: #ffffff;
      box-shadow: 0 1px 2px rgba(15, 23, 42, 0.2);
      transition: transform 0.2s cubic-bezier(0.22, 1, 0.36, 1);
    }
    .win-toggle.on {
      background: #0284c7;
    }
    .win-toggle.on .thumb {
      transform: translateX(14px);
    }
  `,
})
export class TrayPopoverComponent {
  readonly state = inject(WorkspaceState);

  readonly positions: readonly { value: DockPosition; label: string }[] = [
    { value: 'left', label: 'Trái' },
    { value: 'center', label: 'Giữa' },
    { value: 'right', label: 'Phải' },
  ];
  readonly speeds: readonly { value: CursorSpeed; label: string }[] = [
    { value: 'standard', label: 'Tiêu chuẩn' },
    { value: 'fastest', label: 'Nhanh nhất' },
  ];

  @HostListener('window:nexa-prefs-updated', ['$event'])
  onPrefsUpdated(event: Event): void {
    this.state.applyRemoteSkydivePreferences((event as CustomEvent).detail);
  }

  @HostListener('document:keydown.escape')
  onEsc(): void {
    this.state.hideTrayPopover();
  }

  setPosition(pos: DockPosition): void {
    this.state.setDockPosition(pos);
  }

  setSpeed(speed: CursorSpeed): void {
    this.state.setCursorSpeed(speed);
  }

  toggleVad(): void {
    this.state.setLocalVadEnabled(!this.state.localVadEnabled());
  }

  toggleBgNoFocus(): void {
    this.state.setBackgroundNoFocus(!this.state.backgroundNoFocus());
  }
}
