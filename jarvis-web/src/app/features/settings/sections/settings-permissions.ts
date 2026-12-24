import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { concatMap, finalize, from, toArray } from 'rxjs';

import { ActionMode, ToolDefinition, ToolPermission } from '../../../core/models/tool';
import { toolDescription, toolTitle } from '../../../core/models/tool-vi';
import { requestError } from '../../../core/services/auth-service';
import { ToolService } from '../../../core/services/tool-service';
import { WorkspaceState } from '../../../core/services/workspace-state';
import { NexaSettingsRowComponent } from '../../../shared/ui/nexa-settings-row';

@Component({
  selector: 'nexa-settings-permissions',
  imports: [FormsModule, NexaSettingsRowComponent, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="section-stack" lang="vi" aria-label="Quyền và tự động hóa">
      @if (notice()) {
        <p class="banner ok" role="status">{{ notice() }}</p>
      }
      @if (error()) {
        <p class="banner err" role="alert">{{ error() }}</p>
      }

      <div class="settings-card">
        <nexa-settings-row
          title="Quyền gửi dữ liệu Cloud AI"
          description="Cấu hình Hỏi mỗi lần, Luôn cho phép hoặc Không cho phép được quản lý tập trung tại một nơi."
          badge="Quản lý ở mục AI"
          badgeTone="info">
          <a routerLink="/settings/ai" class="nx-btn secondary sm">Mở mục AI và mô hình</a>
        </nexa-settings-row>
      </div>

      @if (deviceId()) {
        <div class="settings-card">
          <div class="sec-inline-head">
            <div>
              <h3>Phạm vi tự động hóa Windows ({{ trustedCount() }} quyền tin cậy)</h3>
              <p class="muted-note">
                Thao tác rủi ro cao hoặc ngoài phạm vi luôn yêu cầu xác nhận trực tiếp từ Owner; không tự cấp toàn quyền.
              </p>
            </div>
            <button
              class="nx-btn danger sm"
              type="button"
              [disabled]="busy() || !trustedCount()"
              (click)="revokeAll()">
              Thu hồi mọi quyền tin cậy
            </button>
          </div>

          <nexa-settings-row
            title="Tự động cho phép thao tác AI đề xuất"
            description="Khi bật cho thiết bị này, AI tự chạy không cần thẻ duyệt với: thông tin hệ thống, âm lượng, mở ứng dụng đã xác minh danh tính, điều khiển cửa sổ, nhạc và video, tìm kiếm, chọn và điều khiển tab đã kết nối, thao tác trình duyệt/YouTube và đọc trang trên YouTube, Google Search (/search), GitHub, Facebook (trừ trang đăng nhập/tài khoản/thanh toán). Mọi thao tác tệp/thư mục và đọc trang ngoài danh sách trên vẫn luôn hỏi xác nhận. Rủi ro: AI hiểu sai có thể tự mở trang, mở ứng dụng hoặc đổi âm lượng; lịch sử thực thi vẫn ghi lại đầy đủ."
            [badge]="aiAutoApprove() ? 'Đang bật' : 'Đang tắt'"
            [badgeTone]="aiAutoApprove() ? 'violet' : 'info'">
            <label class="nx-switch">
              <input
                type="checkbox"
                [checked]="aiAutoApprove()"
                [disabled]="aiAutoBusy()"
                aria-label="Tự động cho phép thao tác AI đề xuất"
                (change)="toggleAiAutoApprove($event)" />
              <span class="nx-switch-track" aria-hidden="true"></span>
            </label>
          </nexa-settings-row>

          @if (state.selectedDevice()?.capabilities?.includes('personal_tab')) {
            <nexa-settings-row title="Tiện ích trình duyệt"
              [description]="permission('personal_tab')?.mode === 'BLOCKED'
                ? 'Đang chặn điều khiển tab cá nhân. Hãy cho phép công cụ này bên dưới.'
                : (aiAutoApprove() ? 'Tự điều khiển phát, dừng, tua và chọn tab khi tiện ích đã kết nối. Đọc nội dung và đóng tab vẫn cần xác nhận.' : 'Ghép đôi bằng biểu tượng NEXA trên tab cần điều khiển. Mỗi lệnh cần xác nhận.')"
              [badge]="state.selectedDevice()?.connectedBrowsers?.join(', ') || 'Chưa kết nối'"
              badgeTone="info" />
          }
          @for (item of scopeTools; track item.code) {
            <nexa-settings-row
              [title]="item.name"
              [description]="item.code === 'set_system_volume' ? 'Mức tuyệt đối trong khoảng ' + minimum + '% – ' + maximum + '%' : 'Áp dụng cho thiết bị ' + (state.selectedDevice()?.name ?? '')"
              [badge]="modeText(permission(item.code))"
              [badgeTone]="modeClass(permission(item.code))">
              <div class="policy-btns">
                <button type="button" class="nx-btn secondary sm" [disabled]="busy()" (click)="policy(item.code, 'ALWAYS_ASK')">
                  Luôn hỏi
                </button>
                <button type="button" class="nx-btn secondary sm" [disabled]="busy()" (click)="policy(item.code, 'TRUSTED_SCOPE')">
                  Tin cậy
                </button>
                <button type="button" class="nx-btn danger sm" [disabled]="busy()" (click)="policy(item.code, 'BLOCKED')">
                  Chặn
                </button>
              </div>
            </nexa-settings-row>
          }

          <div class="volume-range">
            <label class="field">
              <span>Âm lượng tin cậy tối thiểu (%)</span>
              <input class="nx-input" type="number" min="0" max="100" [(ngModel)]="minimum" />
            </label>
            <label class="field">
              <span>Âm lượng tin cậy tối đa (%)</span>
              <input class="nx-input" type="number" min="0" max="100" [(ngModel)]="maximum" />
            </label>
          </div>

          <nexa-settings-row
            title="Website tin cậy cho công cụ mở trang web"
            description="Chỉ tự mở đúng địa chỉ đã chọn trên thiết bị Windows."
            [badge]="modeText(permission('browser_open_url'))"
            [badgeTone]="modeClass(permission('browser_open_url'))">
            <div class="policy-btns">
              <select class="nx-select mini-sel" aria-label="Chọn website tin cậy" [(ngModel)]="website">
                @for (u of permission('browser_open_url')?.trustedOptions ?? []; track u) {
                  <option [value]="u">{{ u }}</option>
                }
              </select>
              <button
                type="button"
                class="nx-btn sm"
                [disabled]="busy() || !website"
                (click)="policy('browser_open_url', 'TRUSTED_SCOPE')">
                Cấp quyền
              </button>
              <button
                type="button"
                class="nx-btn secondary sm"
                [disabled]="busy()"
                (click)="policy('browser_open_url', 'ALWAYS_ASK')">
                Luôn hỏi
              </button>
            </div>
          </nexa-settings-row>

          <nexa-settings-row
            title="Quyền trình duyệt chỉ định"
            [description]="namedBrowserScope()"
            [badge]="modeText(permission('browser_open_in'))"
            [badgeTone]="modeClass(permission('browser_open_in'))">
            <div class="policy-btns">
              <button type="button" class="nx-btn secondary sm" [disabled]="busy()" (click)="policy('browser_open_in', 'ALWAYS_ASK')">
                Luôn hỏi
              </button>
              <button type="button" class="nx-btn danger sm" [disabled]="busy()" (click)="policy('browser_open_in', 'BLOCKED')">
                Chặn
              </button>
            </div>
          </nexa-settings-row>

          <nexa-settings-row
            title="Tự mở ứng dụng thông thường"
            description="Cho phép mở nhanh các ứng dụng đã xác minh trong danh sách thiết bị; ứng dụng mới hoặc thay đổi vẫn hỏi."
            [badge]="openAppLabel()"
            [badgeTone]="modeClass(permission('open_application'))">
            <div class="policy-btns">
              <button type="button" class="nx-btn secondary sm" [disabled]="busy()" (click)="policy('open_application', 'ALWAYS_ASK')">
                Luôn hỏi
              </button>
              <button type="button" class="nx-btn secondary sm" [disabled]="busy()" (click)="policy('open_application', 'TRUSTED_SCOPE')">
                Tự mở ứng dụng thông thường
              </button>
              <button type="button" class="nx-btn danger sm" [disabled]="busy()" (click)="policy('open_application', 'BLOCKED')">
                Chặn
              </button>
              <a routerLink="/settings/thiet-bi" class="nx-btn ghost sm">Xem danh sách ứng dụng</a>
            </div>
          </nexa-settings-row>
        </div>

        @if (catalogTools().length) {
          <div class="settings-card" aria-labelledby="catalog-automation-title">
            <h3 id="catalog-automation-title">Quyền theo công cụ</h3>
            @for (item of catalogTools(); track item.code) {
              @if (permission(item.code); as entry) {
                <nexa-settings-row
                  [title]="toolTitle(item)"
                  [description]="toolDescription(item)"
                  [badge]="autoRoutine(item.code) && entry.allowed ? 'Tự duyệt thao tác thường' : modeText(entry)"
                  [badgeTone]="modeClass(entry)">
                  <div class="policy-btns">
                    <button type="button" class="nx-btn secondary sm" [disabled]="busy()"
                      [attr.aria-pressed]="entry.mode === 'ALWAYS_ASK'" (click)="policy(item.code, 'ALWAYS_ASK')">
                      {{ autoRoutine(item.code) ? 'Cho phép' : 'Luôn hỏi' }}
                    </button>
                    @if (entry.emptyTrustedScope) {
                      <button type="button" class="nx-btn secondary sm" [disabled]="busy()"
                        [attr.aria-pressed]="entry.mode === 'TRUSTED_SCOPE'" (click)="policy(item.code, 'TRUSTED_SCOPE')">
                        Tin cậy
                      </button>
                    }
                    <button type="button" class="nx-btn danger sm" [disabled]="busy()"
                      [attr.aria-pressed]="entry.mode === 'BLOCKED'" (click)="policy(item.code, 'BLOCKED')">
                      Chặn
                    </button>
                  </div>
                </nexa-settings-row>
              }
            }
          </div>
        }
      } @else {
        <div class="settings-card empty-callout">
          <span>Hãy ghép nối ít nhất một Windows Agent để cấu hình quyền và phạm vi tự động hóa.</span>
          <a routerLink="/settings/thiet-bi" class="nx-btn secondary sm">Đi tới Thiết bị và ứng dụng</a>
        </div>
      }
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

    h3 {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-md);
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .muted-note {
      margin: var(--nx-space-1) 0 0;
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }

    .sec-inline-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: var(--nx-space-3);
      flex-wrap: wrap;
      padding-bottom: var(--nx-space-2);
      border-bottom: 1px solid var(--nx-border-subtle);
    }

    .policy-btns {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--nx-space-2);
    }

    .mini-sel {
      min-width: 196px;
      padding: 6px var(--nx-space-3);
      font-size: var(--nx-text-sm);
    }

    .volume-range {
      padding: var(--nx-space-3) 0;
      border-bottom: 1px solid var(--nx-border-subtle);
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(175px, 1fr));
      gap: var(--nx-space-3);
    }

    .field {
      display: grid;
      gap: var(--nx-space-1);
    }

    .field span {
      font-size: var(--nx-text-xs);
      font-weight: 500;
      color: var(--nx-text);
    }

    .empty-callout {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: var(--nx-space-3);
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }

    .banner {
      margin: 0;
      padding: var(--nx-space-2) var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      font-size: var(--nx-text-sm);
    }

    .banner.ok {
      background: var(--nx-ok-subtle);
      color: var(--nx-ok);
    }

    .banner.err {
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
    }

    @media (forced-colors: active) {
      .settings-card {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class SettingsPermissionsSection {
  private readonly tools = inject(ToolService);
  private readonly destroy = inject(DestroyRef);
  readonly state = inject(WorkspaceState);

  readonly deviceId = this.state.selectedDeviceId;
  readonly permissions = signal<ToolPermission[]>([]);
  readonly trustedCount = computed(
    () => this.permissions().filter((p) => p.mode === 'TRUSTED_SCOPE').length,
  );
  readonly busy = signal(false);
  readonly aiAutoApprove = signal(false);
  readonly aiAutoBusy = signal(false);
  readonly error = signal('');
  readonly notice = signal('');

  minimum = 0;
  maximum = 60;
  website = '';

  readonly scopeTools = [
    { code: 'get_system_metrics', name: 'Xem CPU và RAM' },
    { code: 'get_disk_information', name: 'Xem dung lượng ổ đĩa' },
    { code: 'get_battery_information', name: 'Xem trạng thái pin' },
    { code: 'get_system_volume', name: 'Đọc âm lượng' },
    { code: 'set_system_volume', name: 'Đặt âm lượng trong phạm vi' },
  ];

  private readonly catalog = signal<ToolDefinition[]>([]);
  readonly toolTitle = toolTitle;
  readonly toolDescription = toolDescription;
  readonly catalogTools = computed(() => {
    const customRows = new Set([
      ...this.scopeTools.map((item) => item.code), 'browser_open_url', 'browser_open_in', 'open_application',
    ]);
    return this.catalog().filter((tool) => tool.enabled && !customRows.has(tool.code));
  });

  private readonly permissionRevision = computed(
    () => this.state.selectedDevice()?.permissionRevision,
  );

  constructor() {
    this.tools.list().pipe(takeUntilDestroyed(this.destroy)).subscribe({
      next: (tools) => this.catalog.set(tools),
      error: (e) => this.fail(e),
    });
    effect((cleanup) => {
      const id = this.deviceId();
      if (!id) {
        this.permissions.set([]);
        this.aiAutoApprove.set(false);
        return;
      }
      this.permissionRevision();
      this.aiAutoApprove.set(false);
      const sub = this.tools.permissions(id).subscribe({
        next: (p) => {
          this.permissions.set(p);
          this.website =
            p.find((item) => item.toolCode === 'browser_open_url')?.trustedUrl ??
            p.find((item) => item.toolCode === 'browser_open_url')?.trustedOptions?.[0] ??
            '';
          const volume = p.find((item) => item.toolCode === 'set_system_volume')?.trustedScope;
          const min = volume?.['minPercent'];
          this.minimum = typeof min === 'number' ? min : 0;
          const max = volume?.['maxPercent'];
          this.maximum = typeof max === 'number' ? max : 60;
        },
        error: (e) => this.fail(e),
      });
      const autoSub = this.tools.aiAutoApprove(id).subscribe({
        next: (s) => this.aiAutoApprove.set(s.enabled),
        error: (e) => this.fail(e),
      });
      cleanup(() => {
        sub.unsubscribe();
        autoSub.unsubscribe();
      });
    });
  }

  permission(code: string): ToolPermission | undefined {
    return this.permissions().find((p) => p.toolCode === code);
  }

  permissionChanged(value: ToolPermission): void {
    this.permissions.update((items) => {
      const exists = items.some((p) => p.toolCode === value.toolCode);
      return exists ? items.map((p) => (p.toolCode === value.toolCode ? value : p)) : [...items, value];
    });
  }

  namedBrowserScope(): string {
    const scope = this.permission('browser_open_in')?.trustedScope;
    if (!scope) return 'Cấp quyền theo phạm vi ngay trên thẻ duyệt thao tác.';
    if (scope['siteScope'] === 'youtube') {
      return String(scope['browser']) + ' · YouTube (trang chủ, tìm kiếm, video chọn từ kết quả đã xác minh)';
    }
    const site = scope['searchSite'];
    return String(scope['browser']) + ' · ' + (site ? 'Tìm kiếm trên ' + site : String(scope['url']));
  }

  openAppLabel(): string {
    const perm = this.permission('open_application');
    if (perm?.mode === 'TRUSTED_SCOPE') return 'Tự mở ứng dụng thông thường';
    if (perm?.mode === 'BLOCKED' || (perm && !perm.allowed)) return 'Chặn';
    return 'Luôn hỏi';
  }

  autoRoutine(code: string): boolean {
    return this.aiAutoApprove() && [
      'personal_tab', 'media_control', 'video_control', 'tab_titles', 'media_now_playing',
      'window_control', 'audio_control', 'display_control', 'system_info', 'site_search',
      'list_open_windows', 'focus_window',
    ].includes(code);
  }

  modeText(value: ToolPermission | undefined): string {
    return value?.mode === 'TRUSTED_SCOPE'
      ? 'Tin cậy theo phạm vi'
      : value?.allowed
        ? 'Luôn hỏi'
        : 'Chặn';
  }

  modeClass(value: ToolPermission | undefined): string {
    return value?.mode === 'TRUSTED_SCOPE' ? 'violet' : value?.allowed ? 'info' : 'danger';
  }

  policy(code: string, mode: ActionMode): void {
    const device = this.deviceId();
    if (this.busy() || !device) return;
    const scope: Record<string, number> =
      code === 'set_system_volume' ? { minPercent: this.minimum, maxPercent: this.maximum } : {};
    if (mode === 'TRUSTED_SCOPE') {
      const promptMsg =
        code === 'open_application'
          ? 'Cho phép tự mở các ứng dụng đủ điều kiện trong danh sách hiện tại? Quyền gắn với danh tính và dấu vân tay ứng dụng. Ứng dụng mới hoặc thay đổi vẫn cần xác nhận.'
          : 'Cấp quyền tự thực hiện ' +
            (this.scopeTools.find((t) => t.code === code)?.name ?? this.catalogTools().filter((t) => t.code === code).map(toolTitle)[0] ?? this.website) +
            ' trên thiết bị này?';
      if (!window.confirm(promptMsg)) {
        return;
      }
    }
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    this.tools
      .setPolicy(
        device,
        code,
        mode,
        mode === 'TRUSTED_SCOPE' && code === 'browser_open_url' ? this.website : undefined,
        mode === 'TRUSTED_SCOPE' && code !== 'browser_open_url' && code !== 'open_application' ? scope : undefined,
      )
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (p) => {
          if (this.deviceId() === device) this.permissionChanged(p);
        },
        error: (e) => this.fail(e),
      });
  }

  revokeAll(): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    const id = this.deviceId();
    from(this.permissions().filter((p) => p.mode === 'TRUSTED_SCOPE'))
      .pipe(
        concatMap((p) => this.tools.setPolicy(id, p.toolCode, 'ALWAYS_ASK')),
        toArray(),
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (items) => {
          items.forEach((p) => this.permissionChanged(p));
          this.notice.set('Đã thu hồi toàn bộ quyền tin cậy trên thiết bị.');
        },
        error: (e) => this.fail(e),
      });
  }

  toggleAiAutoApprove(event: Event): void {
    const input = event.target as HTMLInputElement;
    const next = input.checked;
    const id = this.deviceId();
    if (this.aiAutoBusy() || !id) {
      input.checked = this.aiAutoApprove();
      return;
    }
    if (
      next &&
      !window.confirm(
        'Bật "Tự động cho phép thao tác AI đề xuất" cho thiết bị này?\n\n' +
          '• Tự chạy: thông tin hệ thống, âm lượng, mở ứng dụng đã xác minh danh tính, điều khiển cửa sổ, nhạc và video, tìm kiếm, chọn và điều khiển tab đã kết nối, thao tác trình duyệt/YouTube, và đọc trang trên YouTube / Google Search (/search) / GitHub / Facebook.\n' +
          '• Luôn hỏi: mọi thao tác tệp/thư mục và đọc trang ngoài danh sách trên.\n' +
          '• Rủi ro: nếu AI hiểu sai ý định, thiết bị có thể tự mở trang, mở ứng dụng hoặc đổi âm lượng; mọi thao tác vẫn được ghi vào lịch sử và bạn có thể tắt lại bất kỳ lúc nào.',
      )
    ) {
      input.checked = false;
      return;
    }
    this.aiAutoBusy.set(true);
    this.error.set('');
    this.notice.set('');
    this.tools
      .setAiAutoApprove(id, next)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.aiAutoBusy.set(false)),
      )
      .subscribe({
        next: (state) => {
          this.aiAutoApprove.set(state.enabled);
          input.checked = state.enabled;
          if (id === this.deviceId()) this.tools.permissions(id).pipe(takeUntilDestroyed(this.destroy)).subscribe({
            next: rows => { if (id === this.deviceId()) this.permissions.set(rows); },
            error: e => this.fail(e),
          });
          this.notice.set(
            state.enabled
              ? 'Đã bật "Tự động cho phép thao tác AI đề xuất" cho thiết bị.'
              : 'Đã tắt "Tự động cho phép thao tác AI đề xuất". Mọi bước AI sẽ hỏi xác nhận.',
          );
        },
        error: (e) => {
          input.checked = this.aiAutoApprove();
          this.fail(e);
        },
      });
  }

  private fail(error: unknown): void {
    this.error.set(requestError(error, 'Không cập nhật được quyền thiết bị.'));
  }
}
