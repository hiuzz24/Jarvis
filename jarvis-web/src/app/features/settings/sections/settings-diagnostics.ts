import { CommandIssueBacklog } from './command-issue-backlog';
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';

import { ToolRequest } from '../../../core/models/tool';
import { toolLabels, toolName } from '../../../core/models/tool-vi';
import { modelDisplayName } from '../../../core/services/chat-service';
import { DeviceFeed } from '../../../core/services/device-feed';
import { WorkspaceState } from '../../../core/services/workspace-state';
import { deviceStatusLabel, formatDiagnosticToolJson } from '../../../core/settings/settings-model';
import { NexaSettingsRowComponent } from '../../../shared/ui/nexa-settings-row';

@Component({
  selector: 'nexa-settings-diagnostics',
  imports: [DatePipe, NexaSettingsRowComponent, CommandIssueBacklog],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="section-stack" lang="vi" aria-label="Chẩn đoán hệ thống">
      <nexa-command-issue-backlog />
      <div class="settings-card">
        <div class="card-head">
          <div>
            <h3>Sức khỏe kết nối &amp; Bản dựng</h3>
            <p class="card-sub">Theo dõi kết nối máy chủ, trạng thái Agent, mô hình và mã bản dựng.</p>
          </div>
          <button type="button" class="nx-btn secondary sm" (click)="state.loadBuildMeta()">
            Làm mới thông tin bản dựng
          </button>
        </div>

        <nexa-settings-row
          title="Máy chủ NEXA &amp; Luồng sự kiện"
          [description]="state.isDesktopShell() ? 'Môi trường ứng dụng desktop WebView2' : 'Môi trường trình duyệt Web'"
          [badge]="feed.connected() ? 'Đã kết nối' : 'Đang kết nối lại'"
          [badgeTone]="feed.connected() ? 'success' : 'warning'">
          @if (!feed.connected()) {
            <button type="button" class="nx-btn secondary sm" (click)="feed.retryConnection()">
              Thử kết nối lại
            </button>
          }
        </nexa-settings-row>

        <nexa-settings-row
          title="Windows Agent"
          [description]="state.selectedDevice()?.name ?? 'Chưa chọn hoặc chưa ghép nối thiết bị'"
          [badge]="agentLabel()"
          [badgeTone]="state.deviceOnline() ? 'success' : 'warning'" />

        <nexa-settings-row
          title="Phiên bản &amp; Bản dựng"
          [description]="'Mã bản dựng: ' + (state.buildMeta()?.buildId ?? 'môi trường phát triển') + ' · Tệp chính: ' + (state.buildMeta()?.mainJs ?? 'cục bộ')"
          [badge]="state.buildMeta()?.brand ?? 'NEXA'"
          badgeTone="info" />

        <nexa-settings-row
          title="Mô hình AI mặc định &amp; Gần nhất"
          [description]="'Mặc định: ' + modelLabel(state.defaultModel()) + ' · Lần chạy cuối: ' + modelLabel(state.latestTurn()?.actualModel)"
          [badge]="state.deepseekConfigured() ? 'DeepSeek sẵn sàng' : 'DeepSeek chưa bật'"
          [badgeTone]="state.deepseekConfigured() ? 'success' : ''" />
      </div>

      <div class="settings-card">
        <div class="card-head">
          <div>
            <h3>Lịch sử yêu cầu công cụ ({{ feed.toolHistory().length }})</h3>
            <p class="card-sub">Dữ liệu kỹ thuật và cấu trúc JSON chỉ hiển thị tại đây.</p>
          </div>
        </div>

        @for (req of feed.toolHistory().slice(0, 20); track req.id) {
          <article class="diag-item">
            <div class="diag-top">
              <div class="diag-main">
                <strong>{{ name(req) }}</strong>
                <span class="diag-meta">{{ req.createdAt | date:'dd/MM HH:mm:ss' }} · {{ req.deviceName }}</span>
              </div>
              <span
                class="j-badge"
                [class]="req.status === 'SUCCEEDED' ? 'success' : req.status === 'FAILED' || req.status === 'DENIED' ? 'danger' : 'info'">
                {{ labels[req.status] }}
              </span>
            </div>

            <details class="diag-json">
              <summary>Xem JSON kỹ thuật</summary>
              <pre>{{ formatJson(req) }}</pre>
            </details>
          </article>
        } @empty {
          <p class="muted-note">Chưa có yêu cầu công cụ nào trong phiên hiện tại.</p>
        }
      </div>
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

    .card-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: var(--nx-space-3);
      padding-bottom: var(--nx-space-2);
      border-bottom: 1px solid var(--nx-border-subtle);
    }

    .card-head h3 {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-md);
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .card-sub {
      margin: var(--nx-space-1) 0 0;
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .diag-item {
      padding: var(--nx-space-3) 0;
      border-bottom: 1px solid var(--nx-border-subtle);
      display: grid;
      gap: var(--nx-space-2);
    }

    .diag-item:last-child {
      border-bottom: 0;
    }

    .diag-top {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
    }

    .diag-main {
      display: grid;
      gap: 2px;
      min-width: 0;
    }

    .diag-main strong {
      font-size: var(--nx-text-md);
      font-weight: 500;
      color: var(--nx-text-strong);
    }

    .diag-meta,
    .muted-note {
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
      margin: 0;
    }

    .diag-json {
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .diag-json summary {
      cursor: pointer;
      color: var(--nx-accent);
      font-weight: 500;
    }

    .diag-json pre {
      margin: var(--nx-space-2) 0 0;
      padding: var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-subtle);
      color: var(--nx-text);
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-xs);
      line-height: 1.5;
      overflow-x: auto;
      max-height: 260px;
    }

    @media (forced-colors: active) {
      .settings-card,
      .diag-json pre {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class SettingsDiagnosticsSection {
  readonly feed = inject(DeviceFeed);
  readonly state = inject(WorkspaceState);
  readonly name = toolName;
  readonly labels = toolLabels;

  agentLabel(): string {
    const dev = this.state.selectedDevice();
    if (!dev) return 'Chưa có thiết bị';
    return deviceStatusLabel(dev.status, this.feed.connected());
  }

  modelLabel(model: string | null | undefined): string {
    return model ? modelDisplayName(model) : 'Chưa có';
  }

  formatJson(req: ToolRequest): string {
    return formatDiagnosticToolJson(req);
  }
}
