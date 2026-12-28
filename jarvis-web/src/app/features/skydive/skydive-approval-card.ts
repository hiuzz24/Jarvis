import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

@Component({
  selector: 'nexa-skydive-approval-card',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="approval-card" role="alertdialog" aria-live="assertive" [attr.aria-label]="summary()">
      <div class="approval-content">
      <div class="approval-head">
        <span class="amber-dot" aria-hidden="true"></span>
        <span class="approval-text">{{ summary() }}</span>
      </div>
      @if (toolCode()) { <div class="approval-tool">Công cụ: {{ toolCode() }}</div> }
      @if (argumentText()) { <details><summary>Đối số thao tác</summary><pre>{{ argumentText() }}</pre></details> }
      <p class="approval-policy">{{ policyText() }}</p>
      </div>
      <div class="approval-actions">
        <button type="button" class="btn-approve" [disabled]="busy()" (click)="approve.emit()">
          {{ approveLabel() }}
        </button>
        <button type="button" class="btn-deny" [disabled]="busy()" (click)="deny.emit()">
          {{ denyLabel() }}
        </button>
      </div>
    </div>
  `,
  styles: `
    @keyframes fadeSlideDown {
      from { opacity: 0; transform: translateY(-6px) scale(0.98); }
      to { opacity: 1; transform: translateY(0) scale(1); }
    }
    .approval-card {
      width: min(360px, 90vw);
      box-sizing: border-box;
      max-height: 240px;
      padding: 14px;
      border-radius: 16px;
      background: rgba(255, 255, 255, 0.9);
      backdrop-filter: blur(28px) saturate(180%);
      -webkit-backdrop-filter: blur(28px) saturate(180%);
      border: 1px solid rgba(0, 0, 0, 0.08);
      box-shadow: 0 16px 40px rgba(15, 23, 42, 0.13);
      display: flex;
      flex-direction: column;
      gap: 12px;
      animation: fadeSlideDown 0.2s cubic-bezier(0.22, 1, 0.36, 1);
      color: #0f172a;
      font-family: 'Segoe UI', 'Inter', -apple-system, sans-serif;
    }
    .approval-content { min-height: 0; overflow-y: auto; display: flex; flex-direction: column; gap: 10px; }
    .approval-head {
      display: flex;
      align-items: center;
      gap: 10px;
      font-size: 13px;
      line-height: 1.4;
    }
    .amber-dot {
      width: 8px;
      height: 8px;
      border-radius: 999px;
      background: #f59e0b;
      flex: none;
    }
    .approval-text {
      font-weight: 500;
      display: -webkit-box;
      -webkit-line-clamp: unset;
      -webkit-box-orient: vertical;
      overflow-wrap: anywhere;
    }
    pre { white-space: pre-wrap; overflow-wrap: anywhere; max-height: 180px; overflow: auto; font-size: 11px; }
    .approval-tool, .approval-policy { font-size: 11px; margin: 0; }
    .approval-actions {
      flex-shrink: 0;
      display: flex;
      align-items: center;
      gap: 8px;
    }
    button {
      flex: 1;
      padding: 7px 12px;
      border-radius: 12px;
      font-size: 12px;
      font-weight: 500;
      border: 0;
      cursor: pointer;
      transition: background-color 0.16s ease, transform 0.12s ease;
    }
    button:disabled { opacity: 0.6; cursor: default; }
    .btn-approve {
      background: #0f172a;
      color: #ffffff;
    }
    .btn-approve:hover:not(:disabled) { background: #1e293b; }
    .btn-deny {
      background: rgba(0, 0, 0, 0.05);
      color: #334155;
    }
    .btn-deny:hover:not(:disabled) { background: rgba(0, 0, 0, 0.09); }
  `,
})
export class SkydiveApprovalCardComponent {
  readonly summary = input.required<string>();
  readonly policyText = input('Chỉ thực hiện trong phạm vi đã duyệt; Hủy sẽ từ chối thao tác này.');
  readonly toolCode = input('');
  readonly argumentText = input('');
  readonly approveLabel = input('Duyệt (Enter)');
  readonly denyLabel = input('Hủy (Esc)');
  readonly busy = input(false);
  readonly approve = output<void>();
  readonly deny = output<void>();
}
