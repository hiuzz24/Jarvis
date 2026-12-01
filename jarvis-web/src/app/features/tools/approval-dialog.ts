import { DatePipe, KeyValuePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, ElementRef, input, output, viewChild } from '@angular/core';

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
              <h2 id="approval-title">Yêu cầu xác nhận tác vụ</h2>
              <p class="dlg-sub">
                {{ item.status === 'PENDING_APPROVAL' ? 'Cần Owner cho phép trước khi thực thi' : ui.decided }}
              </p>
            </div>
          </div>
          @if (item.riskLevel) {
            <span
              class="j-badge"
              [class]="item.riskLevel === 'HIGH' ? 'danger' : item.riskLevel === 'MEDIUM' ? 'warning' : 'info'">
              {{ risks[item.riskLevel] }}
            </span>
          }
        </header>

        <div class="intent-card nx-glass-subtle">
          <p class="intent-text">{{ humanIntent() }}</p>
          <p class="intent-scope">
            Thiết bị: <strong>{{ item.deviceName }}</strong>
            @if (item.approval?.expiresAt; as exp) {
              · Hết hạn {{ exp | date:'HH:mm:ss' }}
            }
          </p>
        </div>

        <details class="tech-details">
          <summary>Chi tiết kỹ thuật &amp; tham số</summary>
          <dl class="dlg-details">
            <div>
              <dt>{{ ui.tool }}</dt>
              <dd class="mono">{{ item.toolCode }}</dd>
            </div>
            @if (item.application; as app) {
              <div>
                <dt>Ứng dụng</dt>
                <dd>{{ app.name }}</dd>
              </div>
              <div>
                <dt>Đích thực thi</dt>
                <dd class="mono">{{ app.target }}</dd>
              </div>
            } @else {
              @for (entry of item.arguments | keyvalue; track entry.key) {
                <div>
                  <dt>{{ label(entry.key) }}</dt>
                  <dd class="mono">{{ value(entry.value) }}</dd>
                </div>
              }
            }
          </dl>
        </details>

        @if (item.status !== 'PENDING_APPROVAL') {
          <div class="dlg-result">
            <span
              class="j-badge"
              [class]="item.status === 'SUCCEEDED' ? 'success' : item.status === 'DENIED' || item.status === 'FAILED' ? 'danger' : 'info'">
              {{ labels[item.status] }}
            </span>
            <span>{{ item.status === 'SUCCEEDED' ? 'Đã thực thi thành công.' : item.status === 'DENIED' ? 'Đã từ chối thao tác.' : ui.decided }}</span>
          </div>
        }
      }

      @if (error()) {
        <p class="dlg-error" role="alert">{{ error() }}</p>
      }

      <div class="actions">
        <button class="j-btn ghost sm" type="button" (click)="close()" [disabled]="busy()">{{ ui.close }}</button>
        @if (request()?.status === 'PENDING_APPROVAL') {
          <button class="j-btn danger sm" type="button" (click)="decision.emit(false)" [disabled]="busy()">
            {{ ui.deny }}
          </button>
          <button class="j-btn sm" type="button" (click)="decision.emit(true)" [disabled]="busy()">
            Cho phép lần này
          </button>
          @if (canTrust()) {
            <button class="j-btn secondary sm" type="button" (click)="trust()" [disabled]="busy()">
              Luôn cho phép trong phạm vi này
            </button>
          }
        }
      </div>
    </dialog>
  `,
  styles: `
    .approval-dialog {
      display: grid;
      gap: 1rem;
    }

    .approval-dialog:not([open]) {
      display: none;
    }

    .dlg-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
    }

    .dlg-title-group {
      display: flex;
      align-items: center;
      gap: 0.7rem;
    }

    .dlg-icon {
      width: 34px;
      height: 34px;
      display: grid;
      place-items: center;
      border-radius: 0.75rem;
      background: rgba(251, 191, 36, 0.14);
      color: var(--nx-warning);
    }

    .dlg-icon.high-risk {
      background: var(--nx-danger-soft);
      color: var(--nx-danger);
    }

    h2 {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: 0.92rem;
      font-weight: 600;
      color: var(--nx-text);
    }

    .dlg-sub {
      margin: 0.12rem 0 0;
      font-size: 0.72rem;
      color: var(--nx-text-muted);
    }

    .intent-card {
      padding: 0.9rem 1rem;
      border-radius: 0.95rem;
      display: grid;
      gap: 0.45rem;
    }

    .intent-text {
      margin: 0;
      font-size: 0.85rem;
      line-height: 1.55;
      color: var(--nx-text);
    }

    .intent-scope {
      margin: 0;
      font-size: 0.74rem;
      color: var(--nx-text-muted);
    }

    .tech-details {
      font-size: 0.75rem;
      color: var(--nx-text-muted);
    }

    .tech-details summary {
      cursor: pointer;
    }

    .dlg-details {
      margin: 0.6rem 0 0;
      padding: 0.7rem 0.85rem;
      border-radius: 0.75rem;
      background: rgba(9, 10, 14, 0.65);
      border: 1px solid var(--nx-border-faint);
      display: grid;
      gap: 0.45rem;
    }

    .dlg-details > div {
      display: grid;
      grid-template-columns: 120px minmax(0, 1fr);
      gap: 0.5rem;
    }

    dt {
      color: var(--nx-text-muted);
    }

    dd {
      margin: 0;
      color: var(--nx-text-secondary);
      overflow-wrap: anywhere;
    }

    .mono {
      font-family: var(--nx-font-mono);
      font-size: 0.7rem;
    }

    .dlg-result {
      display: flex;
      align-items: center;
      gap: 0.6rem;
      font-size: 0.78rem;
      color: var(--nx-text-secondary);
    }

    .dlg-error {
      margin: 0;
      font-size: 0.78rem;
      color: #fecaca;
    }

    .actions {
      display: flex;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: 0.5rem;
      padding-top: 0.25rem;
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
  readonly decision = output<boolean | 'trust'>();
  readonly canTrust = computed(() => {
    const request = this.request();
    if (!request || request.riskLevel === 'HIGH') return false;
    if (request.toolCode === 'open_application') return !!request.application;
    if (request.toolCode === 'youtube_entities') return true;
    const url = String(request.arguments?.['url'] ?? '');
    return request.toolCode === 'browser_open_in' && request.arguments?.['mode'] === 'normal' &&
      (['https://www.youtube.com/', 'https://www.google.com/', 'https://github.com/', 'https://www.facebook.com/'].includes(url) ||
        url.startsWith('https://www.youtube.com/results?search_query=') ||
        url.startsWith('https://www.google.com/search?q=') ||
        /^https:\/\/www\.youtube\.com\/watch\?v=[A-Za-z0-9_-]{11}$/.test(url));
  });

  trust(): void {
    const request = this.request();
    if (!request || !this.canTrust()) return;
    const url = String(request.arguments?.['url'] ?? '');
    const video = /^https:\/\/www\.youtube\.com\/watch\?v=/.test(url);
    const scope = request.toolCode === 'open_application'
      ? request.application?.name
      : request.toolCode === 'youtube_entities'
        ? 'Tìm kênh và video YouTube công khai (chỉ đọc)'
        : video
          ? 'YouTube trên ' + request.arguments?.['browser'] + ' (trang chủ, tìm kiếm và video chọn từ kết quả đã xác minh)'
          : (url.split('?')[0] + ' · ' + request.arguments?.['browser']);
    const note = request.toolCode === 'youtube_entities'
      ? 'Các lượt tìm trên YouTube sau này sẽ tự chạy.'
      : video
        ? 'Các thao tác YouTube trong phạm vi này sẽ tự chạy trên đúng trình duyệt đã xác minh. Quyền mới thay phạm vi cũ của công cụ này.'
        : 'Phạm vi tìm kiếm áp dụng cho các từ khóa sau này trên cùng dịch vụ. Quyền mới thay phạm vi cũ của công cụ này.';
    if (window.confirm('Lưu quyền cho thiết bị này: ' + scope + '?\n' + note)) this.decision.emit('trust');
  }
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  readonly humanIntent = computed(() => {
    const item = this.request();
    if (!item) return '';
    if (item.toolCode === 'browser_open_in' && item.arguments?.['mode'] === 'managed') {
      return 'NEXA cần mở phiên điều khiển riêng với hồ sơ cá nhân để thao tác trên trang.';
    }
    if (item.application?.name && item.toolCode !== 'browser_open_in') {
      return `NEXA muốn mở ứng dụng ${item.application.name} trên máy tính của bạn.`;
    }
    if (item.toolCode === 'set_system_volume' && item.arguments?.['percent'] !== undefined) {
      return `NEXA muốn điều chỉnh âm lượng thành ${item.arguments['percent']}% trên thiết bị đầu ra hiện tại.`;
    }
    if ((item.toolCode === 'browser_open_url' || item.toolCode === 'browser_open_in') && item.arguments?.['url']) {
      return `NEXA muốn mở liên kết ${item.arguments['url']} trong trình duyệt.`;
    }
    return `NEXA muốn thực hiện tác vụ: ${toolName(item)}.`;
  });

  show(): void {
    if (!this.dialog().nativeElement.open) this.dialog().nativeElement.showModal();
  }

  close(): void {
    this.dialog().nativeElement.close();
  }
}
