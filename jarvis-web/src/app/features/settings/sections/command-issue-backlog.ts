import { regression, testCases } from '../../../core/models/command-issues';
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { finalize, Subscription } from 'rxjs';
import { CommandIssueGroup, CommandIssueView, commandIssueExport, issueCategories } from '../../../core/models/command-issues';
import { CommandIssueService } from '../../../core/services/command-issue-service';
import { requestError } from '../../../core/services/auth-service';
import { WorkspaceState } from '../../../core/services/workspace-state';

@Component({
  selector: 'nexa-command-issue-backlog', imports: [DatePipe, FormsModule], changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="settings-card" aria-labelledby="command-issues-heading">
      <div class="controls">
        <div><h3 id="command-issues-heading">Yêu cầu chưa hoàn tất</h3>
          <p>Gom lỗi lặp để rà soát theo đợt. Từ chối quyền, hủy, cần làm rõ và chưa hỗ trợ được ghi riêng; không mặc định là lỗi phần mềm.</p></div>
        <button type="button" class="nx-btn secondary sm" (click)="reload()" [disabled]="loading() || busy()">Làm mới danh sách</button>
      </div>
      <div class="controls">
        <label>Khoảng thời gian <select class="nx-select" [(ngModel)]="days" (ngModelChange)="reload()" [disabled]="busy()">
          <option [ngValue]="7">7 ngày</option><option [ngValue]="30">30 ngày</option><option [ngValue]="90">90 ngày</option></select></label>
        <label>Phạm vi <select class="nx-select" [(ngModel)]="deviceOnly" (ngModelChange)="reload()" [disabled]="busy()">
          <option [ngValue]="false">Mọi thiết bị của tôi</option><option [ngValue]="true" [disabled]="!state.selectedDevice()">Thiết bị đang chọn</option></select></label>
        <label><input type="checkbox" [(ngModel)]="includeReviewed" (ngModelChange)="reload()" [disabled]="busy()" /> Gồm nhóm đã rà soát</label>
        <label>Loại <select class="nx-select" [(ngModel)]="category" (ngModelChange)="clearSelection()" [disabled]="busy()">
          <option value="">Tất cả nguyên nhân</option>
          @for (entry of categories; track entry[0]) { <option [value]="entry[0]">{{ entry[1] }}</option> }
        </select></label>
      </div>
      @if (error()) { <p role="alert">{{ error() }}</p> }
      <p role="status" aria-live="polite">{{ loading() ? 'Đang đọc lịch sử cục bộ…' : notice() }}</p>
      @if (view(); as data) {
        @if (data.performance?.length) {
          <details>
            <summary>So sánh prompt và catalog · {{data.days}} ngày</summary>
            <p>Tối đa 12 cặp gần đây theo lần dùng cuối, gồm cả lượt đã rà soát. Hoàn tất tính trên mọi lượt kết thúc. Lỗi gồm lỗi kỹ thuật, chưa hoàn thành và báo sai. Thời gian gồm cả chờ duyệt.</p>
            @for (row of data.performance; track $index) {
              <article class="issue">
                <strong>{{row.prompt.slice(0,10)}} / {{row.catalog.slice(0,10)}}</strong>
                <span>{{row.succeeded}}/{{row.total}} hoàn tất ({{(100 * row.succeeded / row.total).toFixed(1)}}%) · {{row.failed}} lỗi · trung bình {{row.meanMillis}} ms</span>
                <span>{{row.measured ? row.tokens : 'Chưa có số đo'}} token · có dữ liệu cho {{row.measured}}/{{row.total}} lượt</span>
                @if (data.performance?.[$index + 1]; as prior) {
                  @if (regression(row,prior)) {
                    <span class="warning">Tỷ lệ lỗi cao hơn nhóm kế ít nhất 10 điểm %. Cần kiểm tra lại với cùng bộ câu.</span>
                  }
                }
              </article>
            }
          </details>
        }
        <p>{{ data.occurrenceCount }} lượt · {{ data.groups.length }} nhóm trong {{ data.days }} ngày. Chỉ tải khi mở hoặc đổi bộ lọc / làm mới.</p>
        @if (data.truncated) { <p class="warning">Đang hiển thị {{ data.limit }} lượt gần nhất; số đếm và bản xuất chỉ thuộc phần này. Thu hẹp thời gian hoặc chọn thiết bị để xem đủ.</p> }
        <div class="controls">
          <button type="button" class="nx-btn secondary sm" (click)="selectAll()" [disabled]="busy() || !groups().length">Chọn các nhóm đang hiển thị</button>
          <button type="button" class="nx-btn secondary sm" (click)="exportTests()" [disabled]="busy() || !selection().size">Tạo ca kiểm thử</button>
          <button type="button" class="nx-btn secondary sm" (click)="exportSelected()" [disabled]="busy() || !selection().size">Xuất danh sách đã chọn (JSON)</button>
          <button type="button" class="nx-btn secondary sm" (click)="review(true)" [disabled]="busy() || !selection().size">Đánh dấu đã rà soát</button>
          @if (includeReviewed) { <button type="button" class="nx-btn secondary sm" (click)="review(false)" [disabled]="busy() || !selection().size">Đưa lại vào danh sách</button> }
        </div>
        <p>Bản xuất chỉ gồm mã lỗi, công cụ, số lần và mã tham chiếu; không có câu lệnh hay kế hoạch thô. “Đã rà soát” không có nghĩa đã sửa. Lỗi mới sẽ xuất hiện lại.</p>
        @for (group of groups(); track group.id) {
          <article class="issue">
            <label><input type="checkbox" [checked]="selection().has(group.id)" (change)="toggle(group.id)" [disabled]="busy()" />
              <strong>{{ categoryLabel(group.category) }} · {{ group.count }} lần</strong></label>
            <p><code>{{ group.code }}</code> @if (group.diagnostic) { · <code>{{ group.diagnostic }}</code> }</p>
            <p>{{ group.provider }} · {{ group.model }} · Thiết bị {{ group.deviceId?.slice(0, 8) ?? 'chưa chọn' }}</p>
            <p>Dấu prompt: {{ group.promptDigest?.slice(0, 12) ?? 'chưa có' }} · Catalog: {{ group.catalogDigest?.slice(0, 12) ?? 'chưa có' }}</p>
            <p>Công cụ: {{ toolNames(group) }} · Gần nhất {{ group.lastSeen | date:'dd/MM HH:mm:ss' }} · {{ group.reviewedCount }} lượt đã rà soát</p>
            <details><summary>Xem tối đa 3 ví dụ cục bộ đã che</summary>
              <p>Câu gốc ở lịch sử chat. Không gửi các ví dụ này lên Cloud; phải viết câu giả lập trước khi đo AI.</p>
              @for (sample of group.samples; track sample.id) { <div class="sample"><p>{{ sample.command }}</p><small>{{ sample.at | date:'dd/MM HH:mm:ss' }} · Request {{ sample.id }}</small></div> }
            </details>
          </article>
        } @empty { <p>Không có yêu cầu phù hợp trong khoảng và bộ lọc này.</p> }
      }
    </section>
  `,
  styles: `
    .settings-card { display:grid; gap:var(--nx-space-3); padding:var(--nx-space-4); border:1px solid var(--nx-border-subtle); border-radius:var(--nx-radius-lg); background:var(--nx-bg-raised); }
    .controls { display:flex; flex-wrap:wrap; gap:var(--nx-space-3); align-items:center; }
    h3,p { margin:0; } p,small { color:var(--nx-muted); font-size:var(--nx-text-xs); line-height:1.6; overflow-wrap:anywhere; }
    h3 { font-family:var(--nx-font-display); font-size:var(--nx-text-md); }
    label { display:flex; align-items:center; gap:var(--nx-space-2); font-size:var(--nx-text-xs); }
    .issue { display:grid; gap:var(--nx-space-2); padding:var(--nx-space-3) 0; border-top:1px solid var(--nx-border-subtle); }
    .sample { padding:var(--nx-space-2); background:var(--nx-bg-subtle); margin-top:var(--nx-space-2); }
    summary { cursor:pointer; } .warning,[role=alert] { color:var(--nx-warning); }
  `,
})
export class CommandIssueBacklog {
  private readonly api = inject(CommandIssueService);
  private readonly destroy = inject(DestroyRef);
  readonly state = inject(WorkspaceState);
  readonly categories = Object.entries(issueCategories);
  readonly view = signal<CommandIssueView | null>(null);
  readonly loading = signal(false); readonly busy = signal(false); readonly error = signal(''); readonly notice = signal('');
  readonly selection = signal(new Set<string>()); readonly filterCategory = signal('');
  days = 30; deviceOnly = false; includeReviewed = false;
  get category(): string { return this.filterCategory(); }
  set category(value: string) { this.filterCategory.set(value); }
  readonly groups = computed(() => (this.view()?.groups ?? []).filter(x => !this.filterCategory() || x.category === this.filterCategory()));
  private load?: Subscription;
  constructor() { this.reload(); this.destroy.onDestroy(() => this.load?.unsubscribe()); }
  reload(): void {
    this.load?.unsubscribe(); this.error.set(''); this.loading.set(true); this.clearSelection();
    const device = this.deviceOnly ? this.state.selectedDevice()?.id : undefined;
    if (this.deviceOnly && !device) {
      this.view.set(null); this.loading.set(false); this.error.set('Chọn thiết bị trước khi lọc.'); return;
    }
    this.load = this.api.list(this.days, this.includeReviewed, device)
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false)))
      .subscribe({ next: value => this.view.set(value), error: e => { this.view.set(null); this.error.set(requestError(e, 'Chưa đọc được danh sách lỗi.')); } });
  }
  categoryLabel(category: string): string { return issueCategories[category] ?? 'Khác'; }
  toolNames(group: CommandIssueGroup): string { return group.tools.join(', ') || 'Chưa có bước thực thi'; }
  clearSelection(): void { this.selection.set(new Set()); }
  toggle(id: string): void { this.selection.update(old => { const next = new Set(old); next.has(id) ? next.delete(id) : next.add(id); return next; }); }
  selectAll(): void { this.selection.set(new Set(this.groups().map(x => x.id))); }
  private selected(): CommandIssueGroup[] { return this.groups().filter(x => this.selection().has(x.id)); }
  review(reviewed: boolean): void {
    const ids = [...new Set(this.selected().flatMap(x => x.requestIds))]; if (!ids.length || this.busy()) return;
    this.busy.set(true); this.error.set('');
    this.api.review(ids, reviewed).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false)))
      .subscribe({ next: () => { this.notice.set(reviewed ? 'Đã ghi nhận rà soát; lịch sử vẫn được giữ nguyên.' : 'Đã đưa các lượt vào danh sách chưa rà soát.'); this.reload(); },
        error: e => this.error.set(requestError(e, 'Chưa lưu được trạng thái rà soát.')) });
  }
  readonly regression = regression;
  exportTests(): void {
    const cases = testCases(this.selected());
    if (!cases.length) return;
    const link = document.createElement('a');
    link.href = URL.createObjectURL(new Blob([JSON.stringify({version:1,cases},null,2)],{type:'application/json'}));
    link.download = 'nexa-regression-cases.json';
    link.click();
    setTimeout(()=>URL.revokeObjectURL(link.href),1000);
    this.notice.set('Đã tạo danh sách kiểm thử. Dùng scripts/issue-regression.mjs để trích câu giả lập theo công cụ.');
  }

  exportSelected(): void {
    const view = this.view(); if (!view || !this.selection().size) return;
    const url = URL.createObjectURL(new Blob([commandIssueExport(view, this.selected())], { type: 'application/json' }));
    const link = document.createElement('a'); link.href = url; link.download = 'nexa-command-issues.json'; link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000); this.notice.set('Đã tạo danh sách kỹ thuật; không kèm nội dung câu lệnh.');
  }
}
