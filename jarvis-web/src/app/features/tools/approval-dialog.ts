import { DatePipe, KeyValuePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, ElementRef, input, output, viewChild } from '@angular/core';

import { ToolRequest } from '../../core/models/tool';
import { fieldLabel, fieldValue, risks, toolLabels, toolName, toolsVi } from '../../core/models/tool-vi';
import { JarvisIcon } from '../../shared/icon';

@Component({
  selector: 'jarvis-approval-dialog',
  imports: [DatePipe, KeyValuePipe, JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dialog #dialog class="j-dialog approval-dialog" lang="vi" aria-labelledby="approval-title">
      @if (request(); as item) {
        <header class="dlg-head">
          <div class="dlg-title-group">
            <span class="dlg-icon" [class.high-risk]="item.riskLevel === 'HIGH'">
              <jarvis-icon [name]="item.riskLevel === 'HIGH' ? 'alert' : 'shield'" [size]="18" />
            </span>
            <div>
              <h2 id="approval-title">{{ ui.approval }}</h2>
              <p class="dlg-sub">
                {{ item.status === 'PENDING_APPROVAL' ? 'Đang chờ xác nhận từ Owner' : ui.decided }}
              </p>
            </div>
          </div>
          @if (item.riskLevel) {
            <span
              class="j-badge"
              [class]="item.riskLevel === 'HIGH' ? 'danger' : item.riskLevel === 'MEDIUM' ? 'warning' : 'info'">
              {{ ui.risk }}: {{ risks[item.riskLevel] }}
            </span>
          }
        </header>

        <dl class="dlg-details">
          <div>
            <dt>{{ ui.tool }}</dt>
            <dd>
              <strong>{{ name(item) }}</strong>
              <span class="tool-code">{{ item.toolCode }}</span>
            </dd>
          </div>
          <div>
            <dt>{{ ui.device }}</dt>
            <dd>{{ item.deviceName }}</dd>
          </div>
          @if (item.application; as app) {
            <div>
              <dt>Ứng dụng</dt>
              <dd>{{ app.name }}</dd>
            </div>
            <div>
              <dt>{{ app.mechanism === 'AUMID' ? 'Mã ứng dụng Windows' : 'Executable' }}</dt>
              <dd class="mono">{{ app.target }}</dd>
            </div>
            @if (app.reason) {
              <div>
                <dt>Lưu ý bảo mật</dt>
                <dd>{{ app.reason }}</dd>
              </div>
            }
          } @else {
            @for (entry of item.arguments | keyvalue; track entry.key) {
              <div>
                <dt>{{ label(entry.key) }}</dt>
                <dd class="mono">{{ value(entry.value) }}</dd>
              </div>
            }
          }
          <div>
            <dt>Phạm vi quyền</dt>
            <dd>{{ item.trusted ? 'Tin cậy theo phạm vi' : 'Yêu cầu xác nhận thủ công' }}</dd>
          </div>
        </dl>

        @if (item.status === 'PENDING_APPROVAL') {
          <div class="dlg-notice" [class.high-risk]="item.riskLevel === 'HIGH'">
            <p>{{ ui.confirm }}</p>
            <p class="expiry">{{ ui.approvalExpiry }} · {{ item.approval?.expiresAt | date:'HH:mm:ss' }}</p>
          </div>
        } @else {
          <div class="dlg-result" [attr.data-status]="item.status">
            <span
              class="j-badge"
              [class]="item.status === 'SUCCEEDED' ? 'success' : item.status === 'DENIED' || item.status === 'FAILED' ? 'danger' : 'info'">
              {{ labels[item.status] }}
            </span>
            <span>
              @if (item.status === 'SUCCEEDED') {
                Đã thực hiện công cụ thành công.
              } @else if (item.status === 'DENIED') {
                Yêu cầu đã bị từ chối.
              } @else if (item.status === 'RUNNING' || item.status === 'QUEUED') {
                Đang thực hiện trên Windows Agent…
              } @else {
                {{ ui.decided }}
              }
            </span>
          </div>
          @if (item.trusted) {
            <p class="dlg-info">{{ ui.trustUsed }}</p>
          }
        }
      }

      @if (error()) {
        <p class="dlg-error" role="alert">{{ error() }}</p>
      }

      <div class="actions">
        <button class="j-btn ghost" type="button" (click)="close()" [disabled]="busy()">{{ ui.close }}</button>
        @if (request()?.status === 'PENDING_APPROVAL') {
          <button class="j-btn danger" type="button" (click)="decision.emit(false)" [disabled]="busy()">
            <jarvis-icon name="x" [size]="15" />
            {{ ui.deny }}
          </button>
          <button class="j-btn" type="button" (click)="decision.emit(true)" [disabled]="busy()">
            <jarvis-icon name="check" [size]="15" />
            {{ ui.approve }}
          </button>
        }
      </div>
    </dialog>
  `,
  styles: `
    .approval-dialog {
      display: grid;
      gap: 1.1rem;
    }

    .approval-dialog:not([open]) {
      display: none;
    }

    .dlg-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: 0.75rem;
    }

    .dlg-title-group {
      display: flex;
      align-items: center;
      gap: 0.75rem;
    }

    .dlg-icon {
      width: 38px;
      height: 38px;
      display: grid;
      place-items: center;
      border-radius: var(--radius-md);
      background: var(--accent-primary-soft);
      border: 1px solid rgba(56, 189, 248, 0.35);
      color: var(--accent-primary);
    }

    .dlg-icon.high-risk {
      background: var(--danger-soft);
      border-color: rgba(248, 113, 113, 0.4);
      color: var(--danger);
    }

    h2 {
      margin: 0;
      font-size: var(--text-lg);
      font-weight: 660;
    }

    .dlg-sub {
      margin: 0.15rem 0 0;
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .dlg-details {
      margin: 0;
      display: grid;
      gap: 0.65rem;
      padding: 0.9rem 1rem;
      border-radius: var(--radius-md);
      border: 1px solid var(--border-subtle);
      background: var(--surface-2);
    }

    .dlg-details > div {
      display: grid;
      grid-template-columns: 140px minmax(0, 1fr);
      gap: 0.5rem;
      align-items: baseline;
    }

    dt {
      color: var(--text-muted);
      font-size: var(--text-xs);
      font-weight: 600;
    }

    dd {
      margin: 0;
      font-size: var(--text-sm);
      color: var(--text-primary);
      overflow-wrap: anywhere;
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.45rem;
    }

    .tool-code {
      font-family: var(--font-mono);
      font-size: 0.72rem;
      color: var(--text-muted);
    }

    .mono {
      font-family: var(--font-mono);
      font-size: var(--text-xs);
    }

    .dlg-notice {
      padding: 0.75rem 0.95rem;
      border-radius: var(--radius-md);
      border: 1px solid rgba(251, 191, 36, 0.3);
      background: var(--warning-soft);
      font-size: var(--text-xs);
      color: #fde68a;
    }

    .dlg-notice.high-risk {
      border-color: rgba(248, 113, 113, 0.38);
      background: var(--danger-soft);
      color: #fecaca;
    }

    .dlg-notice p,
    .dlg-info {
      margin: 0;
      font-size: var(--text-xs);
      color: var(--accent-secondary);
    }

    .dlg-result {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 0.65rem;
      padding: 0.78rem 0.9rem;
      border-radius: var(--radius-md);
      background: var(--surface-2);
      border: 1px solid var(--border-subtle);
      font-size: var(--text-xs);
      color: var(--text-primary);
    }

    .expiry {
      margin-top: 0.3rem !important;
      opacity: 0.85;
      font-family: var(--font-mono);
    }

    .dlg-error {
      margin: 0;
      color: #fca5a5;
      font-size: var(--text-xs);
    }

    .actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: 0.55rem;
    }
  `,
})
export class ApprovalDialog {
  readonly ui = toolsVi;
  readonly risks = risks;
  readonly labels = toolLabels;
  readonly name = toolName;
  readonly label = fieldLabel;
  readonly value = fieldValue;

  readonly request = input<ToolRequest | null>(null);
  readonly busy = input(false);
  readonly error = input('');
  readonly decision = output<boolean>();
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  show(): void {
    if (!this.dialog().nativeElement.open) this.dialog().nativeElement.showModal();
  }

  close(): void {
    this.dialog().nativeElement.close();
  }
}
