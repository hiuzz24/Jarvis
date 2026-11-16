import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, ElementRef, HostListener, inject, input, output, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';

import { LiveStatus } from '../core/models/health';
import { DeviceFeed } from '../core/services/device-feed';
import { HealthService } from '../core/services/health-service';
import { WorkspaceState } from '../core/services/workspace-state';
import { JarvisIcon } from '../shared/icon';
import { StatusIndicator } from '../shared/status-indicator';

@Component({
  selector: 'jarvis-connection-status-popover',
  imports: [DatePipe, RouterLink, JarvisIcon, StatusIndicator],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (open()) {
      <div class="popover-backdrop" (click)="close.emit()" aria-hidden="true"></div>
      <section
        #panel
        class="status-popover"
        role="dialog"
        aria-label="Chi tiết trạng thái và kết nối"
        tabindex="-1">
        <header class="pop-head">
          <strong>Trạng thái kết nối</strong>
          <button
            type="button"
            class="pop-refresh"
            (click)="refreshHealth()"
            [disabled]="checking()"
            title="Kiểm tra kết nối">
            <jarvis-icon name="refresh" [size]="14" />
          </button>
        </header>

        <div class="pop-rows">
          <div class="pop-row">
            <span class="pop-label">Windows Agent</span>
            <div class="pop-val">
              @if (state.devices().length > 1) {
                <select
                  class="pop-select"
                  #devPick
                  [value]="state.selectedDeviceId()"
                  (change)="state.selectDevice(devPick.value)"
                  aria-label="Chọn Windows Agent">
                  @for (dev of state.devices(); track dev.id) {
                    <option [value]="dev.id">{{ dev.name }}</option>
                  }
                </select>
              } @else if (state.selectedDevice(); as dev) {
                <span class="pop-name">{{ dev.name }}</span>
              } @else {
                <span class="pop-muted">Chưa ghép nối</span>
              }
              <jarvis-status [value]="agentStatus()" />
            </div>
          </div>

          @if (state.selectedDevice()?.lastHeartbeatAt; as hb) {
            <div class="pop-row">
              <span class="pop-label">Heartbeat gần nhất</span>
              <span class="pop-mono">{{ hb | date:'HH:mm:ss' }}</span>
            </div>
          }

          <div class="pop-row">
            <span class="pop-label">Luồng sự kiện SSE</span>
            <span [class.ok]="feed.connected()" [class.warn]="!feed.connected()">
              {{ feed.connected() ? 'Đang kết nối' : 'Đang kết nối lại…' }}
            </span>
          </div>

          <div class="pop-row">
            <span class="pop-label">Qwen Cloud</span>
            <span [class.ok]="state.qwenSummary().configured">
              @if (!state.providers().length) { Đang kiểm tra }
              @else if (!state.qwenSummary().configured) { Chưa cấu hình }
              @else if (state.qwenSummary().failedCheck?.errorCode) { Lỗi gần nhất }
              @else { Sẵn sàng }
            </span>
          </div>

          <div class="pop-row">
            <span class="pop-label">Voice Response</span>
            <span [class.ok]="state.speechConfigured() && state.voiceSettings()?.enabled">
              @if (!state.speechConfigured()) { Chưa cấu hình }
              @else if (state.activeSpeechJob(); as job) { {{ job.status === 'SPEAKING' ? 'Đang nói' : 'Đang tạo giọng nói' }} }
              @else if (state.voiceSettings()?.enabled) { Đang bật }
              @else { Đang tắt }
            </span>
          </div>

          <div class="pop-row">
            <span class="pop-label">Backend / PostgreSQL</span>
            <div class="pop-val">
              <jarvis-status [value]="backend()" />
              <jarvis-status [value]="database()" />
            </div>
          </div>
        </div>

        <footer class="pop-foot">
          <a routerLink="/devices" class="pop-link" (click)="close.emit()">Thiết bị Agent →</a>
          <a routerLink="/settings" class="pop-link" (click)="close.emit()">Cài đặt →</a>
        </footer>
      </section>
    }
  `,
  styles: `
    .popover-backdrop {
      position: fixed;
      inset: 0;
      z-index: 38;
      background: transparent;
    }

    .status-popover {
      position: fixed;
      top: 58px;
      right: 1.25rem;
      width: min(350px, calc(100vw - 2rem));
      z-index: 42;
      display: grid;
      gap: 0.75rem;
      padding: 0.95rem 1.05rem;
      border-radius: var(--radius-lg);
      border: 1px solid rgba(148, 163, 184, 0.16);
      background: rgba(12, 18, 32, 0.97);
      box-shadow: 0 20px 52px rgba(2, 6, 16, 0.65);
      outline: none;
    }

    .pop-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      font-size: var(--text-sm);
      color: var(--text-primary);
    }

    .pop-refresh {
      width: 28px;
      height: 28px;
      display: grid;
      place-items: center;
      border-radius: var(--radius-sm);
      border: 1px solid var(--border-subtle);
      background: transparent;
      color: var(--text-secondary);
      cursor: pointer;
    }

    .pop-refresh:hover:not(:disabled) {
      color: var(--text-primary);
      background: var(--surface-2);
    }

    .pop-rows {
      display: grid;
      gap: 0.55rem;
      padding-block: 0.45rem;
      border-top: 1px solid rgba(148, 163, 184, 0.08);
      border-bottom: 1px solid rgba(148, 163, 184, 0.08);
      font-size: var(--text-xs);
    }

    .pop-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
    }

    .pop-label {
      color: var(--text-muted);
    }

    .pop-val {
      display: flex;
      align-items: center;
      gap: 0.45rem;
    }

    .pop-name {
      color: var(--text-primary);
      font-weight: 560;
    }

    .pop-muted {
      color: var(--text-secondary);
    }

    .pop-mono {
      font-family: var(--font-mono);
      color: var(--text-secondary);
    }

    .pop-select {
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-sm);
      background: var(--surface-2);
      color: var(--text-primary);
      font: inherit;
      font-size: var(--text-xs);
      padding: 0.16rem 0.4rem;
    }

    .ok {
      color: #6ee7b7;
    }

    .warn {
      color: var(--warning);
    }

    .pop-foot {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.5rem;
    }

    .pop-link {
      color: var(--accent-primary);
      text-decoration: none;
      font-size: var(--text-xs);
      font-weight: 560;
    }

    .pop-link:hover {
      text-decoration: underline;
    }
  `,
})
export class ConnectionStatusPopover {
  private readonly health = inject(HealthService);
  readonly feed = inject(DeviceFeed);
  readonly state = inject(WorkspaceState);

  readonly open = input(false);
  readonly close = output<void>();

  readonly backend = signal<LiveStatus>('CHECKING');
  readonly database = signal<LiveStatus>('CHECKING');
  readonly checking = signal(false);

  private readonly panel = viewChild<ElementRef<HTMLElement>>('panel');

  readonly agentStatus = () => {
    if (!this.feed.connected()) return 'UNAVAILABLE' as const;
    const dev = this.state.selectedDevice();
    if (!dev) return this.state.devices().length ? ('OFFLINE' as const) : ('NOT CONNECTED' as const);
    return dev.status;
  };

  constructor() {
    this.refreshHealth(false);
    effect(() => {
      if (this.open()) {
        this.refreshHealth(false);
        queueMicrotask(() => this.panel()?.nativeElement.focus());
      }
    });
  }

  refreshHealth(resetStatus = true): void {
    this.checking.set(true);
    if (resetStatus) {
      this.backend.set('CHECKING');
      this.database.set('CHECKING');
    }
    this.health.application().subscribe((res) => {
      this.backend.set(res ? 'UP' : 'UNAVAILABLE');
      this.checking.set(false);
    });
    this.health.database().subscribe((status) => this.database.set(status));
  }

  @HostListener('document:keydown.escape')
  onEscape(): void {
    if (this.open()) this.close.emit();
  }
}

