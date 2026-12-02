import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';

import { AuthService, requestError } from '../../../core/services/auth-service';
import { DeviceFeed } from '../../../core/services/device-feed';
import {
  AmbientPosition,
  ColorModePreference,
  MotionPreference,
  ThemeVariant,
  WorkspaceState,
} from '../../../core/services/workspace-state';
import { ambientPositionLabel } from '../../../core/settings/settings-model';
import { NexaSilkEntityComponent } from '../../../shared/silk-entity';
import {
  NexaSettingsRowComponent,
  NexaSwitchComponent,
} from '../../../shared/ui/nexa-settings-row';

@Component({
  selector: 'nexa-settings-general',
  imports: [NexaSettingsRowComponent, NexaSwitchComponent, NexaSilkEntityComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="section-stack" lang="vi" aria-label="Giao diện và Cài đặt chung">
      @if (error()) {
        <p class="banner-err" role="alert">{{ error() }}</p>
      }

      <div class="settings-card">
        <nexa-settings-row
          title="Chế độ màu sắc"
          description="Chuyển đổi giữa nền tối, nền sáng dịu hoặc đồng bộ theo Windows."
          [badge]="state.resolvedColorMode() === 'light' ? 'Sáng' : 'Tối'">
          <select
            class="nx-select mini-sel"
            aria-label="Chế độ màu sắc"
            [value]="state.colorModePreference()"
            (change)="setColorMode($any($event.target).value)">
            <option value="dark">Tối</option>
            <option value="light">Sáng</option>
            <option value="system">Theo hệ thống</option>
          </select>
        </nexa-settings-row>

        <div class="theme-wrap">
          <div class="theme-head">
            <span>Bảng màu giao diện</span>
            <span class="theme-hint">Áp dụng tức thì cho cả nền tối và nền sáng</span>
          </div>
          <div class="theme-grid">
            @for (t of themes; track t.id) {
              <button
                type="button"
                class="theme-card"
                [class.selected]="state.themeVariant() === t.id"
                [attr.aria-pressed]="state.themeVariant() === t.id"
                (click)="state.setThemeVariant(t.id)">
                <span class="theme-title">{{ t.label }}</span>
                <span class="theme-sub">{{ t.sub }}</span>
              </button>
            }
          </div>
        </div>

        <nexa-settings-row
          title="Giảm chuyển động"
          description="Tối giản sóng thở Silk Entity và hiệu ứng chuyển cảnh theo Windows hoặc lựa chọn thủ công."
          [badge]="state.reducedMotion() ? 'Đang bật' : 'Tiêu chuẩn'">
          <select
            class="nx-select mini-sel"
            aria-label="Chế độ chuyển động"
            [value]="state.motionPreference()"
            (change)="setMotion($any($event.target).value)">
            <option value="auto">Tự động theo hệ thống</option>
            <option value="high">Chuyển động đầy đủ</option>
            <option value="reduced">Giảm chuyển động</option>
          </select>
        </nexa-settings-row>

        <nexa-settings-row
          title="Tiếp tục chạy nền khi đóng Workspace"
          description="Chỉ ẩn cửa sổ chính và hiện Ambient, không tự bật microphone. Dùng nút &quot;Thoát NEXA&quot; hoặc biểu tượng khay hệ thống để thoát hẳn."
          [badge]="state.keepRunningOnClose() ? 'Đang bật' : 'Đang tắt'"
          [badgeTone]="state.keepRunningOnClose() ? 'info' : ''">
          <nexa-switch
            ariaLabel="Tiếp tục chạy nền khi đóng Workspace"
            [checked]="state.keepRunningOnClose()"
            (checkedChange)="state.setKeepRunningOnClose($event)" />
        </nexa-settings-row>

        <nexa-settings-row
          title="Vị trí cửa sổ Ambient"
          description="Vị trí khởi đầu của cửa sổ Ambient; chế độ Tự do cho phép kéo thả và nhớ vị trí."
          [badge]="positionLabel(state.ambientPosition())">
          <select
            class="nx-select mini-sel"
            aria-label="Vị trí cửa sổ Ambient"
            [value]="state.ambientPosition()"
            (change)="setAmbientPos($any($event.target).value)">
            <option value="free-float">Tự do (kéo thả, nhớ vị trí)</option>
            <option value="bottom-center">Giữa đáy</option>
            <option value="bottom-right">Góc phải đáy</option>
          </select>
        </nexa-settings-row>

        <div class="silk-preview">
          <nexa-silk-entity
            size="md"
            [state]="state.aiState()"
            [reduced]="state.reducedMotion()" />
          <div>
            <strong>Xem trước Silk Entity</strong>
            <p class="muted-note">{{ state.aiStateInfo().label }} · Tự động lưu khi thay đổi</p>
          </div>
        </div>
      </div>

      <div class="settings-card session-card">
        <div>
          <strong>Phiên đăng nhập chủ nhân</strong>
          <p class="muted-note">{{ state.owner()?.username ?? 'Owner' }} · Phiên bảo mật máy chủ</p>
        </div>
        <div class="session-actions">
          <button
            type="button"
            class="nx-btn secondary sm"
            [disabled]="!state.isDesktopShell()"
            [attr.title]="state.isDesktopShell() ? 'Đóng hoàn toàn ứng dụng NEXA Desktop' : 'Khả dụng trên ứng dụng NEXA Desktop'"
            (click)="exitApp()">
            Thoát NEXA
          </button>
          <button type="button" class="nx-btn danger sm" (click)="logout()">Đăng xuất</button>
        </div>
      </div>
    </section>
  `,
  styles: `
    .section-stack {
      display: grid;
      gap: var(--nx-space-4);
    }

    .settings-card {
      padding: var(--nx-space-4);
      border-radius: var(--nx-radius-lg);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-raised);
      display: grid;
      gap: var(--nx-space-2);
    }

    .mini-sel {
      min-width: 196px;
      padding: 6px var(--nx-space-3);
      font-size: var(--nx-text-sm);
    }

    .theme-wrap {
      padding: var(--nx-space-3) 0;
      border-bottom: 1px solid var(--nx-border-subtle);
      display: grid;
      gap: var(--nx-space-2);
    }

    .theme-head {
      display: flex;
      justify-content: space-between;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
      font-size: var(--nx-text-md);
      font-weight: 500;
      color: var(--nx-text-strong);
    }

    .theme-hint {
      font-size: var(--nx-text-xs);
      font-weight: 400;
      color: var(--nx-muted);
    }

    .theme-grid {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: var(--nx-space-2);
    }

    @media (max-width: 600px) {
      .theme-grid {
        grid-template-columns: 1fr;
      }
    }

    .theme-card {
      padding: var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-subtle);
      display: grid;
      gap: 2px;
      text-align: center;
      cursor: pointer;
      transition: border-color var(--nx-dur-2) var(--nx-ease), background var(--nx-dur-2) var(--nx-ease);
    }

    .theme-card:hover {
      border-color: var(--nx-border);
    }

    .theme-card.selected {
      border-color: var(--nx-accent);
      background: var(--nx-accent-subtle);
    }

    .theme-title {
      font-size: var(--nx-text-sm);
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .theme-sub {
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .silk-preview {
      padding-top: var(--nx-space-2);
      display: flex;
      align-items: center;
      gap: var(--nx-space-3);
    }

    .silk-preview strong {
      font-size: var(--nx-text-md);
      color: var(--nx-text-strong);
    }

    .session-card {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: var(--nx-space-3);
    }

    .session-card strong {
      font-size: var(--nx-text-md);
      color: var(--nx-text-strong);
    }

    .session-actions {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
    }

    .muted-note {
      margin: 2px 0 0;
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .banner-err {
      margin: 0;
      padding: var(--nx-space-2) var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
      font-size: var(--nx-text-sm);
    }

    @media (prefers-reduced-motion: reduce) {
      .theme-card {
        transition: none;
      }
    }

    @media (forced-colors: active) {
      .settings-card,
      .theme-card {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class SettingsGeneralSection {
  private readonly auth = inject(AuthService);
  private readonly feed = inject(DeviceFeed);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  readonly state = inject(WorkspaceState);
  readonly error = signal('');

  readonly themes: readonly { readonly id: ThemeVariant; readonly label: string; readonly sub: string }[] = [
    { id: 'ethereal', label: 'Tối giản thanh thoát', sub: 'Mặc định' },
    { id: 'humanized', label: 'Tông ấm thân thiện', sub: 'Dịu ấm' },
    { id: 'monochrome', label: 'Đơn sắc', sub: 'Tương phản gọn' },
  ];

  positionLabel(pos: string): string {
    return ambientPositionLabel(pos);
  }

  setColorMode(raw: string): void {
    if (raw === 'dark' || raw === 'light' || raw === 'system') {
      this.state.setColorMode(raw as ColorModePreference);
    }
  }

  setMotion(raw: string): void {
    if (raw === 'auto' || raw === 'high' || raw === 'reduced') {
      this.state.setSphereQuality(raw as MotionPreference);
    }
  }

  setAmbientPos(raw: string): void {
    if (raw === 'bottom-center' || raw === 'bottom-right' || raw === 'free-float') {
      this.state.setAmbientPosition(raw as AmbientPosition);
    }
  }

  exitApp(): void {
    if (!this.state.isDesktopShell()) return;
    if (
      !window.confirm(
        'Thoát hẳn ứng dụng NEXA? Cửa sổ Ambient sẽ đóng và ứng dụng ngừng chạy nền.',
      )
    ) {
      return;
    }
    this.state.exitDesktop();
  }

  logout(): void {
    this.auth
      .logout()
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: () => {
          this.state.clearSession();
          this.feed.disconnect();
          void this.router.navigate(['/login']);
        },
        error: (e) => this.error.set(requestError(e, 'Không đăng xuất được khỏi phiên hiện tại.')),
      });
  }
}
