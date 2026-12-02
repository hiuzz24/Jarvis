import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';

import { ToolPermission } from '../../../core/models/tool';
import { ToolService } from '../../../core/services/tool-service';
import { WorkspaceState } from '../../../core/services/workspace-state';
import { Devices } from '../../devices/devices';
import { InstalledApplications } from '../../tools/installed-applications';

@Component({
  selector: 'nexa-settings-devices',
  imports: [Devices, InstalledApplications],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="section-stack" lang="vi" aria-label="Thiết bị và ứng dụng">
      @if (notice()) {
        <p class="banner ok" role="status">{{ notice() }}</p>
      }

      <jarvis-devices />

      @if (deviceId()) {
        <jarvis-installed-applications
          [device]="deviceId()"
          [online]="online()"
          [permission]="openAppPermission()"
          (changed)="openAppPermission.set($event)"
          (request)="notice.set('Đã gửi yêu cầu mở ứng dụng.')" />
      } @else {
        <p class="empty-note">
          Ghép nối ít nhất một Windows Agent ở mục trên để xem và quản lý danh sách ứng dụng đã cài đặt.
        </p>
      }
    </section>
  `,
  styles: `
    .section-stack {
      display: grid;
      gap: var(--nx-space-4);
    }

    .banner.ok {
      margin: 0;
      padding: var(--nx-space-2) var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      background: var(--nx-ok-subtle);
      color: var(--nx-ok);
      font-size: var(--nx-text-sm);
    }

    .empty-note {
      margin: 0;
      padding: var(--nx-space-4);
      border-radius: var(--nx-radius-lg);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-raised);
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }
  `,
})
export class SettingsDevicesSection {
  private readonly tools = inject(ToolService);
  readonly state = inject(WorkspaceState);

  readonly deviceId = this.state.selectedDeviceId;
  readonly online = this.state.deviceOnline;
  readonly openAppPermission = signal<ToolPermission | undefined>(undefined);
  readonly notice = signal('');

  private readonly permissionRevision = computed(
    () => this.state.selectedDevice()?.permissionRevision,
  );

  constructor() {
    effect((cleanup) => {
      const id = this.deviceId();
      if (!id) {
        this.openAppPermission.set(undefined);
        return;
      }
      this.permissionRevision();
      const sub = this.tools.permissions(id).subscribe({
        next: (list) => {
          this.openAppPermission.set(list.find((p) => p.toolCode === 'open_application'));
        },
        error: () => {},
      });
      cleanup(() => sub.unsubscribe());
    });
  }
}
