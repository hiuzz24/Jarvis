import { ChangeDetectionStrategy, Component, DestroyRef, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize } from 'rxjs';
import { CommandIssueService } from '../core/services/command-issue-service';
import { JarvisIcon } from './icon';
import { requestError } from '../core/services/auth-service';
@Component({
  selector: 'nexa-report-command-issue', imports: [JarvisIcon], changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<button type="button" class="action-link" (click)="report()" [disabled]="busy() || reported()"
      [title]="reported() ? 'Đã ghi vào danh sách lỗi' : busy() ? 'Đang ghi nhận…' : 'Báo chưa đúng'"
      [attr.aria-label]="reported() ? 'Đã ghi vào danh sách lỗi' : busy() ? 'Đang ghi nhận…' : 'Báo chưa đúng'">
      <jarvis-icon [name]="reported() ? 'check' : 'alert'" [size]="15" />
    </button>
    @if (error()) { <span role="alert">{{ error() }}</span> }<span role="status" aria-live="polite">{{ reported() ? 'Xem tại Cài đặt → Chẩn đoán → Yêu cầu chưa hoàn tất.' : '' }}</span>`,
  styles: `:host { display:inline-flex; align-items:center; flex-wrap:wrap; gap:8px; } button { display:grid; place-items:center; width:30px; height:30px; border-radius:8px; background:none; border:0; color:var(--nx-muted); font:inherit; cursor:pointer; padding:4px; } button:hover { background:var(--orb-hover); color:var(--nx-text-strong); } [role=status] { font-size:var(--nx-text-xs); color:var(--nx-muted); }`,
})
export class ReportCommandIssue {
  readonly requestId = input.required<string>();
  readonly busy = signal(false); readonly reported = signal(false); readonly error = signal('');
  private readonly api = inject(CommandIssueService); private readonly destroy = inject(DestroyRef);
  report(): void {
    if (this.busy() || this.reported()) return;
    this.busy.set(true); this.error.set('');
    this.api.report(this.requestId()).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false)))
      .subscribe({ next: () => this.reported.set(true), error: e => this.error.set(requestError(e, 'Chưa lưu được báo lỗi.')) });
  }
}
