import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, EMPTY, finalize, switchMap, takeWhile, timer } from 'rxjs';

import { ActionMode, ToolPermission, ToolRequest } from '../../core/models/tool';
import { toolHttpError } from '../../core/models/tool-vi';
import { AuthService } from '../../core/services/auth-service';
import { ToolService } from '../../core/services/tool-service';
import { JarvisIcon } from '../../shared/icon';
import { LoadingSkeleton } from '../../shared/loading-skeleton';

interface App {
  id: string;
  name: string;
  publisher: string;
  target: string;
  mechanism: string;
  source: string;
  fingerprint: string;
  available: boolean;
  autoEligible: boolean;
  reason: string;
  icon: string;
}

interface Snapshot {
  loading: boolean;
  applications: App[];
  error: string | null;
}

@Component({
  selector: 'jarvis-installed-applications',
  imports: [JarvisIcon, LoadingSkeleton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="apps-panel j-card" aria-labelledby="installed-apps">
      <div class="apps-head">
        <div>
          <h2 id="installed-apps">Ứng dụng đã cài đặt</h2>
          <p class="apps-sub">
            Phát hiện động từ Windows ({{ apps().length }} mục · {{ eligibleCount() }} đủ điều kiện tự mở).
          </p>
        </div>

        <button
          class="j-btn secondary sm"
          type="button"
          (click)="load(true)"
          [disabled]="loading() || !online()">
          <jarvis-icon name="refresh" [size]="14" />
          Làm mới danh sách
        </button>
      </div>

      <div class="apps-toolbar">
        <label class="search-field">
          <span class="search-label">Tìm kiếm ứng dụng</span>
          <div class="search-input-wrap">
            <jarvis-icon name="search" [size]="15" />
            <input
              #filter
              class="j-input"
              type="search"
              placeholder="Tên ứng dụng hoặc nhà phát hành…"
              [value]="query()"
              (input)="query.set(filter.value)">
          </div>
        </label>

        <div class="filter-chips" role="group" aria-label="Lọc ứng dụng">
          <button
            type="button"
            class="chip-btn"
            [class.active]="filterMode() === 'all'"
            (click)="filterMode.set('all')">
            Tất cả ({{ apps().length }})
          </button>
          <button
            type="button"
            class="chip-btn"
            [class.active]="filterMode() === 'available'"
            (click)="filterMode.set('available')">
            Khả dụng
          </button>
          <button
            type="button"
            class="chip-btn"
            [class.active]="filterMode() === 'trusted'"
            (click)="filterMode.set('trusted')">
            Tự mở được
          </button>
        </div>
      </div>

      <details class="auto-settings">
        <summary>
          <jarvis-icon name="shield-check" [size]="15" />
          <span>Cài đặt · Tự động mở ứng dụng</span>
          <span class="j-badge" [class]="mode() === 'TRUSTED_SCOPE' ? 'violet' : mode() === 'BLOCKED' ? 'danger' : 'info'">
            {{ mode() === 'TRUSTED_SCOPE' ? 'Tự mở ứng dụng thông thường' : mode() === 'BLOCKED' ? 'Chặn' : 'Luôn hỏi' }}
          </span>
        </summary>

        <div class="auto-body">
          <p class="muted">
            Cho phép JARVIS mở các ứng dụng thông thường đã được xác minh trên thiết bị này mà không cần hỏi xác nhận mỗi lần.
          </p>
          <div class="bar">
            <button class="j-btn secondary sm" type="button" (click)="policy('ALWAYS_ASK')" [disabled]="saving()">
              Luôn hỏi
            </button>
            <button class="j-btn sm" type="button" (click)="policy('TRUSTED_SCOPE')" [disabled]="saving() || loading()">
              Tự mở ứng dụng thông thường
            </button>
            <button class="j-btn danger sm" type="button" (click)="policy('BLOCKED')" [disabled]="saving()">
              Chặn
            </button>
          </div>
          <p class="hint">
            Chọn Luôn hỏi hoặc Chặn để thu hồi quyền tự mở. Khi bật, chỉ các phiên bản đã xác minh (khớp chữ ký &amp; fingerprint) trong danh sách hiện tại được cấp quyền.
          </p>

          <details class="portable-details">
            <summary>Đăng ký ứng dụng portable</summary>
            <form class="portable-form" (submit)="$event.preventDefault(); load(true, portable.value)">
              <label>
                <span>Đường dẫn executable</span>
                <input #portable class="j-input" placeholder="D:\\UngDung\\App.exe" required maxlength="300">
              </label>
              <button class="j-btn secondary sm" type="submit" [disabled]="loading()">Đăng ký và làm mới</button>
            </form>
          </details>
        </div>
      </details>

      @if (loading()) {
        <p class="loading-text" role="status">Đang cập nhật ứng dụng…</p>
        <jarvis-loading-skeleton [rows]="3" [rowHeight]="68" label="Đang tải danh sách ứng dụng…" />
      }

      @if (error()) {
        <p class="error" role="alert">{{ error() }}</p>
      }

      <div class="apps-grid">
        @for (app of displayed(); track app.id) {
          <article class="app" [class.unavailable]="!app.available" [attr.data-app-id]="app.id">
            <div class="app-icon" aria-hidden="true">
              @if (app.icon) {
                <img width="28" height="28" [src]="'data:image/png;base64,' + app.icon" alt="">
              } @else {
                <jarvis-icon name="app" [size]="20" />
              }
            </div>

            <div class="app-info">
              <div class="app-title-row">
                <h3>{{ app.name }}</h3>
                @if (isTrusted(app)) {
                  <span class="j-badge violet">Đã cấp quyền tự mở</span>
                } @else if (app.autoEligible) {
                  <span class="j-badge info">Đủ điều kiện tự mở</span>
                } @else {
                  <span class="j-badge warning">Cần xác nhận</span>
                }
              </div>

              <p class="app-meta">
                @if (app.publisher) {
                  <span>{{ app.publisher }} · </span>
                }
                <span [class.text-ok]="app.available">{{ app.available ? 'Khả dụng' : 'Không khả dụng' }}</span>
                <span> · {{ app.mechanism === 'AUMID' ? 'Đóng gói (AUMID)' : 'Executable' }}</span>
              </p>

              @if (app.reason) {
                <p class="app-reason">{{ app.reason }}</p>
              }

              <details class="app-details">
                <summary>Thông tin ứng dụng</summary>
                <p class="mono">{{ app.target }}</p>
                <p class="mono">{{ app.source }} · {{ app.id.slice(0, 8) }}</p>
              </details>
            </div>

            <button
              class="j-btn secondary sm launch-btn"
              type="button"
              [disabled]="!app.available || opening() || loading() || !online()"
              (click)="open(app)">
              Mở
            </button>
          </article>
        } @empty {
          @if (!loading()) {
            <p class="empty-msg">Chưa có ứng dụng phù hợp. Hãy thử từ khóa khác hoặc làm mới danh sách.</p>
          }
        }
      </div>

      @if (hasMore()) {
        <div class="show-more-row">
          <button type="button" class="j-btn secondary sm" (click)="showAll.set(true)">
            Hiển thị tất cả {{ filtered().length }} ứng dụng
          </button>
        </div>
      }
    </section>
  `,
  styles: `
    .apps-panel {
      padding: 1.25rem;
      display: grid;
      gap: 1rem;
    }

    .apps-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 0.75rem;
    }

    h2 {
      margin: 0;
      font-size: var(--text-lg);
      font-weight: 650;
    }

    .apps-sub {
      margin: 0.2rem 0 0;
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .apps-toolbar {
      display: flex;
      align-items: flex-end;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 0.75rem;
    }

    .search-field {
      flex: 1;
      min-width: 240px;
      display: grid;
      gap: 0.35rem;
    }

    .search-label {
      font-size: var(--text-xs);
      font-weight: 600;
      color: var(--text-secondary);
    }

    .search-input-wrap {
      position: relative;
      display: flex;
      align-items: center;
    }

    .search-input-wrap jarvis-icon {
      position: absolute;
      left: 0.72rem;
      color: var(--text-muted);
      pointer-events: none;
    }

    .search-input-wrap .j-input {
      padding-left: 2.2rem;
    }

    .filter-chips {
      display: flex;
      flex-wrap: wrap;
      gap: 0.4rem;
    }

    .chip-btn {
      padding: 0.38rem 0.72rem;
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-pill);
      background: var(--surface-2);
      color: var(--text-secondary);
      font: inherit;
      font-size: var(--text-xs);
      cursor: pointer;
    }

    .chip-btn.active {
      border-color: rgba(56, 189, 248, 0.4);
      background: var(--accent-primary-soft);
      color: #e0f4ff;
      font-weight: 600;
    }

    .auto-settings {
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-md);
      background: var(--surface-2);
      padding: 0.72rem 0.95rem;
    }

    .auto-settings > summary {
      display: flex;
      align-items: center;
      gap: 0.55rem;
      cursor: pointer;
      font-size: var(--text-sm);
      font-weight: 600;
      color: var(--text-primary);
    }

    .auto-settings > summary .j-badge {
      margin-left: auto;
    }

    .auto-body {
      margin-top: 0.85rem;
      display: grid;
      gap: 0.65rem;
    }

    .auto-body p,
    .hint {
      margin: 0;
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .bar {
      display: flex;
      flex-wrap: wrap;
      gap: 0.55rem;
    }

    .portable-details {
      margin-top: 0.25rem;
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .portable-details summary {
      cursor: pointer;
      color: var(--accent-primary);
      font-weight: 560;
    }

    .portable-form {
      margin-top: 0.6rem;
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: 0.6rem;
    }

    .portable-form label {
      flex: 1;
      min-width: 240px;
      display: grid;
      gap: 0.3rem;
    }

    .loading-text {
      margin: 0;
      font-size: var(--text-xs);
      color: var(--accent-primary);
    }

    .apps-grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 360px), 1fr));
      gap: 0.75rem;
    }

    .app {
      display: flex;
      align-items: flex-start;
      gap: 0.75rem;
      padding: 0.9rem;
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-md);
      background: var(--surface-2);
      content-visibility: auto;
      contain-intrinsic-size: auto 120px;
      transition: border-color var(--transition-fast);
    }

    .app:hover {
      border-color: var(--border-default);
    }

    .app.unavailable {
      opacity: 0.72;
    }

    .app-icon {
      width: 36px;
      height: 36px;
      display: grid;
      place-items: center;
      border-radius: var(--radius-sm);
      background: var(--surface-input);
      border: 1px solid var(--border-subtle);
      color: var(--accent-primary);
      flex-shrink: 0;
    }

    .app-info {
      flex: 1;
      min-width: 0;
      display: grid;
      gap: 0.28rem;
    }

    .app-title-row {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 0.4rem;
    }

    h3 {
      margin: 0;
      font-size: var(--text-sm);
      font-weight: 620;
      overflow-wrap: anywhere;
    }

    .app-meta,
    .app-reason {
      margin: 0;
      font-size: var(--text-xs);
      color: var(--text-secondary);
      overflow-wrap: anywhere;
    }

    .text-ok {
      color: var(--success);
    }

    .app-details {
      font-size: 0.72rem;
      color: var(--text-muted);
    }

    .app-details summary {
      cursor: pointer;
      color: var(--accent-primary);
    }

    .app-details p {
      margin: 0.2rem 0 0;
      overflow-wrap: anywhere;
    }

    .mono {
      font-family: var(--font-mono);
    }

    .launch-btn {
      flex-shrink: 0;
    }

    .empty-msg {
      margin: 0;
      font-size: var(--text-sm);
      color: var(--text-muted);
    }

    .show-more-row {
      display: flex;
      justify-content: center;
    }
  `,
})
export class InstalledApplications {
  readonly device = input.required<string>();
  readonly online = input(true);
  readonly permission = input<ToolPermission>();
  readonly request = output<ToolRequest>();
  readonly changed = output<ToolPermission>();

  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);
  private readonly tools = inject(ToolService);
  private readonly destroy = inject(DestroyRef);
  private previousDevice = '';

  readonly apps = signal<App[]>([]);
  readonly query = signal('');
  readonly filterMode = signal<'all' | 'available' | 'trusted'>('all');
  readonly showAll = signal(false);
  readonly error = signal('');
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly opening = signal(false);

  readonly mode = computed(
    () => this.permission()?.mode ?? (this.permission()?.allowed ? 'ALWAYS_ASK' : 'BLOCKED'),
  );

  readonly eligibleCount = computed(() => this.apps().filter((a) => a.autoEligible).length);

  readonly filtered = computed(() => {
    const term = this.query().trim().toLocaleLowerCase('vi');
    const fMode = this.filterMode();
    return this.apps().filter((app) => {
      if (fMode === 'available' && !app.available) return false;
      if (fMode === 'trusted' && !app.autoEligible && !this.isTrusted(app)) return false;
      if (!term) return true;
      return (
        app.name.toLocaleLowerCase('vi').includes(term) ||
        app.publisher.toLocaleLowerCase('vi').includes(term)
      );
    });
  });

  readonly displayed = computed(() => {
    const list = this.filtered();
    if (this.query().trim() || this.showAll() || list.length <= 48) return list;
    return list.slice(0, 48);
  });

  readonly hasMore = computed(
    () => !this.query().trim() && !this.showAll() && this.filtered().length > 48,
  );

  constructor() {
    effect((onCleanup) => {
      const id = this.device();
      if (id !== this.previousDevice) {
        this.apps.set([]);
        this.showAll.set(false);
        this.previousDevice = id;
      }
      if (!id) return;
      if (!this.online()) {
        this.error.set('Thiết bị ngoại tuyến. Bạn vẫn có thể thu hồi quyền tự mở.');
        return;
      }
      const subscription = this.fetch(id, false).subscribe();
      onCleanup(() => subscription.unsubscribe());
    });
  }

  isTrusted(app: App): boolean {
    return this.permission()?.trustedApplications?.[app.id] === app.fingerprint;
  }

  load(refresh: boolean, portablePath?: string): void {
    if (!this.device() || this.loading()) return;
    this.fetch(this.device(), refresh, portablePath).subscribe();
  }

  private fetch(device: string, refresh: boolean, portablePath?: string) {
    this.loading.set(true);
    this.error.set('');
    const url = '/api/v1/devices/' + encodeURIComponent(device) + '/applications';
    const start = refresh
      ? this.auth.mutate<Snapshot>('POST', url + '/refresh', { portablePath })
      : this.http.get<Snapshot>(url);
    return start.pipe(
      switchMap((snapshot) =>
        snapshot.loading
          ? timer(500, 1000).pipe(
              switchMap(() => this.http.get<Snapshot>(url)),
              takeWhile((value, index) => value.loading && index < 100, true),
            )
          : [snapshot],
      ),
      takeUntilDestroyed(this.destroy),
      finalize(() => this.loading.set(false)),
      catchError((error) => {
        this.error.set(
          toolHttpError(error, 'Không thể đọc ứng dụng. Kiểm tra Agent trực tuyến và phiên bản mới.'),
        );
        return EMPTY;
      }),
      switchMap((snapshot) => {
        if (!snapshot.loading) {
          this.apps.set(snapshot.applications);
          if (snapshot.error) {
            this.error.set('Windows chưa hoàn tất phát hiện ứng dụng. Hãy thử làm mới.');
          }
        }
        return EMPTY;
      }),
    );
  }

  policy(mode: ActionMode): void {
    if (this.saving()) return;
    if (
      mode === 'TRUSTED_SCOPE' &&
      !window.confirm(
        'Cho phép tự mở các ứng dụng đủ điều kiện trong danh sách hiện tại? Quyền gắn với danh tính và fingerprint. Ứng dụng mới hoặc thay đổi vẫn cần xác nhận.',
      )
    ) {
      return;
    }
    this.saving.set(true);
    this.tools
      .setPolicy(this.device(), 'open_application', mode)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.saving.set(false)),
      )
      .subscribe({
        next: (permission) => this.changed.emit(permission),
        error: (error) => this.error.set(toolHttpError(error, 'Không thể cập nhật chế độ tự mở.')),
      });
  }

  open(app: App): void {
    if (this.opening()) return;
    this.opening.set(true);
    this.tools
      .request(
        this.device(),
        'open_application',
        { applicationId: app.id, fingerprint: app.fingerprint },
        crypto.randomUUID(),
      )
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.opening.set(false)),
      )
      .subscribe({
        next: (request) => this.request.emit(request),
        error: (error) => this.error.set(toolHttpError(error, 'Không thể gửi yêu cầu mở ứng dụng.')),
      });
  }
}
