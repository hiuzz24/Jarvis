import { DatePipe, JsonPipe, KeyValuePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  OnInit,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, finalize, of } from 'rxjs';

import { ToolRequest, ToolStatus, toolProgress } from '../../core/models/tool';
import {
  fieldLabel,
  fieldValue,
  risks,
  toolError,
  toolHttpError,
  toolName,
  toolsVi,
} from '../../core/models/tool-vi';
import { DeviceFeed } from '../../core/services/device-feed';
import { ToolService } from '../../core/services/tool-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { EmptyState } from '../../shared/empty-state';
import { ExecutionCard } from '../../shared/execution-card';
import { JarvisIcon } from '../../shared/icon';
import { ApprovalDialog } from '../tools/approval-dialog';

type StatusFilter = 'ALL' | 'PENDING_APPROVAL' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'DENIED';

@Component({
  selector: 'jarvis-execution-history',
  imports: [
    ApprovalDialog,
    DatePipe,
    EmptyState,
    ExecutionCard,
    JarvisIcon,
    JsonPipe,
    KeyValuePipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main class="history-page" lang="vi">
      <header class="page-head">
        <div>
          <h1>Lịch sử thực thi</h1>
          <p class="sub">
            Theo dõi theo thời gian thực mọi yêu cầu công cụ, quyết định phê duyệt và kết quả từ Windows Agent.
          </p>
        </div>

        <div class="head-stats">
          <span class="j-badge">{{ records().length }} bản ghi</span>
          @if (!feed.connected()) {
            <span class="j-badge warning">Đang kết nối lại SSE…</span>
          }
        </div>
      </header>

      <!-- Filters -->
      <section class="filter-bar j-card" aria-label="Bộ lọc lịch sử">
        <div class="search-wrap">
          <jarvis-icon name="search" [size]="15" />
          <label class="sr-only" for="history-search">Tìm kiếm lịch sử thực thi</label>
          <input
            id="history-search"
            class="j-input"
            type="search"
            #q
            [value]="query()"
            (input)="query.set(q.value)"
            placeholder="Tìm theo tên công cụ, thiết bị, mã tool hoặc tham số…">
        </div>

        <div class="status-chips" role="group" aria-label="Lọc theo trạng thái">
          <button type="button" class="chip-btn" [class.active]="statusFilter() === 'ALL'" (click)="statusFilter.set('ALL')">
            Tất cả
          </button>
          <button type="button" class="chip-btn" [class.active]="statusFilter() === 'PENDING_APPROVAL'" (click)="statusFilter.set('PENDING_APPROVAL')">
            Đang chờ xác nhận
          </button>
          <button type="button" class="chip-btn" [class.active]="statusFilter() === 'RUNNING'" (click)="statusFilter.set('RUNNING')">
            Đang thực hiện
          </button>
          <button type="button" class="chip-btn" [class.active]="statusFilter() === 'SUCCEEDED'" (click)="statusFilter.set('SUCCEEDED')">
            Thành công
          </button>
          <button type="button" class="chip-btn" [class.active]="statusFilter() === 'FAILED'" (click)="statusFilter.set('FAILED')">
            Thất bại / Lỗi
          </button>
          <button type="button" class="chip-btn" [class.active]="statusFilter() === 'DENIED'" (click)="statusFilter.set('DENIED')">
            Đã từ chối
          </button>
        </div>
      </section>

      <!-- Master-Detail View -->
      <div class="master-detail">
        <section class="list-pane" aria-label="Danh sách thực thi">
          @for (item of filtered(); track item.id) {
            <div
              class="list-item-wrap"
              [class.selected]="selected()?.id === item.id"
              (click)="selectItem(item)">
              <jarvis-execution-card [request]="item" [showRawOutput]="false" (review)="openReview($event)" />
            </div>
          } @empty {
            <jarvis-empty-state
              icon="history"
              title="Không có bản ghi phù hợp"
              description="Thử thay đổi bộ lọc hoặc thực hiện một công cụ để xem nhật ký chi tiết tại đây." />
          }
        </section>

        <aside class="detail-pane j-card" aria-label="Chi tiết thực thi">
          @if (selected(); as item) {
            <div class="detail-head">
              <div>
                <span class="mono-id">{{ item.toolCode }}</span>
                <h2>{{ name(item) }}</h2>
              </div>
              <span class="j-badge" [class]="badgeClass(item.status)">
                {{ statusText(item.status) }}
              </span>
            </div>

            <dl class="detail-grid">
              <div><dt>Mã yêu cầu</dt><dd class="mono">{{ item.id }}</dd></div>
              <div><dt>Thiết bị</dt><dd>{{ item.deviceName }}</dd></div>
              <div><dt>Mức rủi ro</dt><dd>{{ risks[item.riskLevel] }}</dd></div>
              <div><dt>Ủy quyền</dt><dd>{{ item.trusted ? 'Đã thực hiện theo quyền tin cậy.' : 'Phê duyệt thủ công' }}</dd></div>
              <div><dt>Tạo lúc</dt><dd>{{ item.createdAt | date:'dd/MM/yyyy HH:mm:ss' }}</dd></div>
              @if (item.execution?.dispatchedAt; as dt) {
                <div><dt>Gửi tới Agent</dt><dd>{{ dt | date:'HH:mm:ss' }}</dd></div>
              }
              @if (item.execution?.finishedAt; as ft) {
                <div><dt>Hoàn tất</dt><dd>{{ ft | date:'HH:mm:ss' }}</dd></div>
              }
            </dl>

            @if (item.application; as app) {
              <div class="detail-box">
                <h3>Ứng dụng mục tiêu</h3>
                <p><strong>{{ app.name }}</strong> · {{ app.mechanism }}</p>
                <p class="mono">{{ app.target }}</p>
              </div>
            } @else {
              <div class="detail-box">
                <h3>Tham số thao tác</h3>
                <dl class="args-list">
                  @for (entry of item.arguments | keyvalue; track entry.key) {
                    <div>
                      <dt>{{ fieldLabel(entry.key) }}</dt>
                      <dd class="mono">{{ fieldValue(entry.value) }}</dd>
                    </div>
                  } @empty {
                    <p class="muted-small">Không có tham số đầu vào.</p>
                  }
                </dl>
              </div>
            }

            @if (item.errorCode; as code) {
              <p class="error-box" role="alert">{{ describeError(code) }}</p>
            }

            @if (item.status === 'PENDING_APPROVAL') {
              <button class="j-btn" type="button" (click)="openReview(item)">
                <jarvis-icon name="shield" [size]="15" />
                {{ ui.review }}
              </button>
            }

            @if (item.execution?.output; as output) {
              <div class="detail-box">
                <h3>Dữ liệu trả về từ Windows Agent</h3>
                <pre>{{ output | json }}</pre>
              </div>
            }
          } @else {
            <jarvis-empty-state
              icon="info"
              title="Chọn một bản ghi"
              description="Nhấp vào một mục thực thi ở danh sách bên trái để xem chi tiết tham số, dấu thời gian và kết quả từ Agent." />
          }
        </aside>
      </div>
    </main>

    <jarvis-approval-dialog
      [request]="reviewRequest()"
      [busy]="deciding()"
      [error]="decisionError()"
      (decision)="decide($event)" />
  `,
  styles: `
    .history-page {
      display: grid;
      gap: 1.15rem;
      max-width: 1400px;
      margin-inline: auto;
    }

    .page-head {
      display: flex;
      align-items: flex-end;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 0.75rem;
    }

    h1 {
      margin: 0;
      font-size: var(--text-2xl);
      font-weight: 700;
    }

    .sub {
      margin: 0.25rem 0 0;
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .head-stats {
      display: flex;
      gap: 0.5rem;
      align-items: center;
    }

    .filter-bar {
      padding: 0.9rem 1.05rem;
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 0.75rem;
    }

    .search-wrap {
      position: relative;
      flex: 1;
      min-width: 240px;
      display: flex;
      align-items: center;
    }

    .search-wrap jarvis-icon {
      position: absolute;
      left: 0.75rem;
      color: var(--text-muted);
      pointer-events: none;
    }

    .search-wrap .j-input {
      padding-left: 2.2rem;
    }

    .status-chips {
      display: flex;
      flex-wrap: wrap;
      gap: 0.4rem;
    }

    .chip-btn {
      padding: 0.4rem 0.75rem;
      border-radius: var(--radius-pill);
      border: 1px solid var(--border-subtle);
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

    .master-detail {
      display: grid;
      grid-template-columns: minmax(0, 1.15fr) minmax(320px, 0.85fr);
      gap: 1rem;
      align-items: start;
    }

    .list-pane {
      display: grid;
      gap: 0.65rem;
    }

    .list-item-wrap {
      cursor: pointer;
      border-radius: var(--radius-md);
      transition: transform var(--transition-fast);
    }

    .list-item-wrap.selected {
      outline: 2px solid var(--accent-primary);
      outline-offset: 1px;
    }

    .detail-pane {
      position: sticky;
      top: calc(var(--topbar-height) + 1rem);
      padding: 1.2rem;
      display: grid;
      gap: 1rem;
    }

    .detail-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: 0.75rem;
    }

    .mono-id,
    .mono {
      font-family: var(--font-mono);
      font-size: var(--text-xs);
      color: var(--text-muted);
      overflow-wrap: anywhere;
    }

    h2 {
      margin: 0.15rem 0 0;
      font-size: var(--text-lg);
      font-weight: 650;
    }

    h3 {
      margin: 0 0 0.45rem;
      font-size: var(--text-xs);
      text-transform: uppercase;
      letter-spacing: 0.05em;
      color: var(--text-muted);
    }

    .detail-grid,
    .args-list {
      margin: 0;
      display: grid;
      gap: 0.5rem;
    }

    .detail-grid > div,
    .args-list > div {
      display: grid;
      grid-template-columns: 120px minmax(0, 1fr);
      gap: 0.5rem;
      font-size: var(--text-xs);
    }

    dt {
      color: var(--text-muted);
      font-weight: 600;
    }

    dd {
      margin: 0;
      color: var(--text-primary);
      overflow-wrap: anywhere;
    }

    .detail-box {
      padding: 0.85rem;
      border-radius: var(--radius-md);
      border: 1px solid var(--border-subtle);
      background: var(--surface-2);
    }

    .detail-box p {
      margin: 0.25rem 0 0;
      font-size: var(--text-xs);
    }

    .muted-small {
      color: var(--text-muted);
    }

    .error-box {
      margin: 0;
      padding: 0.7rem 0.85rem;
      border-radius: var(--radius-md);
      background: var(--danger-soft);
      border: 1px solid rgba(248, 113, 113, 0.35);
      color: #fecaca;
      font-size: var(--text-xs);
    }

    pre {
      margin: 0;
      padding: 0.7rem;
      border-radius: var(--radius-sm);
      background: var(--surface-input);
      border: 1px solid var(--border-subtle);
      font-family: var(--font-mono);
      font-size: var(--text-xs);
      white-space: pre-wrap;
      overflow-wrap: anywhere;
      max-height: 18rem;
      overflow: auto;
    }

    .sr-only {
      position: absolute;
      width: 1px;
      height: 1px;
      padding: 0;
      margin: -1px;
      overflow: hidden;
      clip: rect(0, 0, 0, 0);
      border: 0;
    }

    @media (max-width: 980px) {
      .master-detail {
        grid-template-columns: 1fr;
      }
      .detail-pane {
        position: static;
      }
    }
  `,
})
export class ExecutionHistory implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly tools = inject(ToolService);
  private readonly destroy = inject(DestroyRef);
  private readonly dialog = viewChild(ApprovalDialog);

  readonly feed = inject(DeviceFeed);
  readonly state = inject(WorkspaceState);
  readonly ui = toolsVi;
  readonly risks = risks;
  readonly name = toolName;
  readonly fieldLabel = fieldLabel;
  readonly fieldValue = fieldValue;
  readonly describeError = toolError;

  private readonly initialHistory = signal<ToolRequest[]>([]);
  readonly query = signal('');
  readonly statusFilter = signal<StatusFilter>('ALL');
  readonly selectedId = signal<string | null>(null);
  readonly activeReceipt = signal<ToolRequest | null>(null);
  readonly deciding = signal(false);
  readonly decisionError = signal('');

  readonly records = computed(() => {
    const live = this.feed.toolHistory();
    if (live.length > 0) return live;
    return this.initialHistory();
  });

  readonly filtered = computed(() => {
    const term = this.query().trim().toLocaleLowerCase('vi');
    const filter = this.statusFilter();
    return this.records().filter((item) => {
      if (filter === 'PENDING_APPROVAL' && item.status !== 'PENDING_APPROVAL') return false;
      if (filter === 'RUNNING' && item.status !== 'RUNNING' && item.status !== 'QUEUED') return false;
      if (filter === 'SUCCEEDED' && item.status !== 'SUCCEEDED') return false;
      if (
        filter === 'FAILED' &&
        item.status !== 'FAILED' &&
        item.status !== 'EXPIRED' &&
        item.status !== 'UNCERTAIN' &&
        item.status !== 'CANCELLED'
      ) {
        return false;
      }
      if (filter === 'DENIED' && item.status !== 'DENIED') return false;
      if (!term) return true;
      const haystack = [
        toolName(item),
        item.toolCode,
        item.deviceName,
        item.application?.name ?? '',
        JSON.stringify(item.arguments ?? {}),
      ]
        .join(' ')
        .toLocaleLowerCase('vi');
      return haystack.includes(term);
    });
  });

  readonly selected = computed(() => {
    const list = this.filtered();
    if (!list.length) return null;
    const id = this.selectedId();
    return list.find((item) => item.id === id) ?? list[0];
  });

  readonly reviewRequest = computed(() => {
    const receipt = this.activeReceipt();
    if (!receipt) return null;
    const current = this.records().find((item) => item.id === receipt.id);
    return current && toolProgress[current.status] >= toolProgress[receipt.status] ? current : receipt;
  });

  ngOnInit(): void {
    if (!this.feed.toolHistory().length) {
      this.http
        .get<ToolRequest[]>('/api/v1/tools/executions')
        .pipe(takeUntilDestroyed(this.destroy), catchError(() => of([])))
        .subscribe((list) => this.initialHistory.set(list));
    }
  }

  selectItem(item: ToolRequest): void {
    this.selectedId.set(item.id);
  }

  openReview(item: ToolRequest): void {
    this.decisionError.set('');
    this.activeReceipt.set(item);
    this.selectedId.set(item.id);
    if (item.status === 'PENDING_APPROVAL') {
      this.dialog()?.show();
    }
  }

  decide(allow: boolean | 'trust'): void {
    const approval = this.reviewRequest()?.approval;
    if (!approval || this.deciding()) return;
    this.deciding.set(true);
    this.decisionError.set('');
    this.tools
      .decide(approval.id, allow)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.deciding.set(false)),
      )
      .subscribe({
        next: (req) => {
          this.activeReceipt.set(req);
          this.dialog()?.close();
        },
        error: (err: unknown) => this.decisionError.set(toolHttpError(err, toolsVi.saveDecision)),
      });
  }

  statusText(status: ToolStatus): string {
    const map: Record<ToolStatus, string> = {
      CREATED: 'Đã tạo',
      PENDING_APPROVAL: 'Đang chờ xác nhận',
      QUEUED: 'Đang xếp hàng',
      RUNNING: 'Đang thực hiện',
      SUCCEEDED: 'Thành công',
      FAILED: 'Thất bại',
      DENIED: 'Đã từ chối',
      EXPIRED: 'Quá thời gian',
      CANCELLED: 'Đã hủy',
      UNCERTAIN: 'Chưa xác định',
    };
    return map[status] ?? status;
  }

  badgeClass(status: ToolStatus): string {
    switch (status) {
      case 'SUCCEEDED':
        return 'success';
      case 'RUNNING':
      case 'QUEUED':
        return 'info';
      case 'PENDING_APPROVAL':
      case 'UNCERTAIN':
      case 'EXPIRED':
        return 'warning';
      case 'FAILED':
      case 'DENIED':
      case 'CANCELLED':
        return 'danger';
      default:
        return '';
    }
  }
}

