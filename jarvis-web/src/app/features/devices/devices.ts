import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize, interval } from 'rxjs';

import { Device, PairCode } from '../../core/models/device';
import { AuthService, requestError } from '../../core/services/auth-service';
import { DeviceFeed } from '../../core/services/device-feed';
import { WorkspaceState } from '../../core/services/workspace-state';
import { StatusIndicator } from '../../shared/status-indicator';

@Component({
  selector: 'jarvis-devices',
  imports: [DatePipe, StatusIndicator],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './devices.html',
  styleUrl: './devices.scss',
})
export class Devices {
  private readonly auth = inject(AuthService);
  private readonly destroy = inject(DestroyRef);
  private readonly pairingDialog = viewChild.required<ElementRef<HTMLDialogElement>>('pairingDialog');
  private readonly revokeDialog = viewChild.required<ElementRef<HTMLDialogElement>>('revokeDialog');
  private readonly time = signal(Date.now());

  readonly feed = inject(DeviceFeed);
  readonly state = inject(WorkspaceState);
  readonly pairing = signal<PairCode | null>(null);
  readonly expired = computed(() => {
    const code = this.pairing();
    return code !== null && Date.parse(code.expiresAt) <= this.time();
  });
  readonly pairingBusy = signal(false);
  readonly pairingError = signal('');
  readonly revokeTarget = signal<Device | null>(null);
  readonly revokeBusy = signal(false);
  readonly revokeError = signal('');

  constructor() {
    interval(1000).pipe(takeUntilDestroyed()).subscribe(() => this.time.set(Date.now()));
  }

  addDevice(): void {
    this.pairing.set(null);
    this.pairingError.set('');
    this.pairingDialog().nativeElement.showModal();
    this.generateCode();
  }

  generateCode(): void {
    if (this.pairingBusy()) return;
    this.pairingBusy.set(true);
    this.pairingError.set('');
    this.auth.mutate<PairCode>('POST', '/api/v1/devices/pair/start').pipe(
      takeUntilDestroyed(this.destroy),
      finalize(() => this.pairingBusy.set(false)),
    ).subscribe({
      next: (pairing) => {
        if (this.pairingDialog().nativeElement.open) this.pairing.set(pairing);
      },
      error: (error: unknown) => this.pairingError.set(requestError(error, 'Không thể tạo mã ghép nối.')),
    });
  }

  closePairing(): void {
    this.pairingDialog().nativeElement.close();
  }

  confirmRevoke(device: Device): void {
    this.revokeTarget.set(device);
    this.revokeError.set('');
    this.revokeDialog().nativeElement.showModal();
  }

  revoke(): void {
    const device = this.revokeTarget();
    if (device === null || this.revokeBusy()) return;
    this.revokeBusy.set(true);
    this.auth.mutate<void>('DELETE', '/api/v1/devices/' + encodeURIComponent(device.id)).pipe(
      takeUntilDestroyed(this.destroy),
      finalize(() => this.revokeBusy.set(false)),
    ).subscribe({
      next: () => this.closeRevoke(),
      error: (error: unknown) => this.revokeError.set(requestError(error, 'Không thể thu hồi quyền thiết bị.')),
    });
  }

  closeRevoke(): void {
    this.revokeDialog().nativeElement.close();
  }
}
