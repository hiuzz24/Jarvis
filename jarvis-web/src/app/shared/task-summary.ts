import { JsonPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input, signal } from '@angular/core';

import { ToolRequest } from '../core/models/tool';
import { toolError, toolName, toolsVi, toolTitleByCode } from '../core/models/tool-vi';
import { TaskStepView, TaskView } from '../core/services/chat-service';
import { JarvisIcon } from './icon';

interface SummaryStep {
  readonly id: string;
  readonly code: string;
  readonly toolLabel: string;
  readonly label: string;
  readonly stateTone: 'success' | 'running' | 'partial' | 'error' | 'waiting' | 'pending';
  readonly stateText: string;
  readonly permissionText: string | null;
  readonly resultSummary: string | null;
  readonly errorText: string | null;
  readonly symbol: string;
}

const BROWSER_NAMES: Readonly<Record<string, string>> = {
  brave: 'Brave',
  edge: 'Edge',
  chrome: 'Chrome',
  firefox: 'Firefox',
};

const PERMISSION_LABELS: Readonly<Record<string, string>> = {
  TRUSTED_SCOPE: 'Quyền tin cậy',
  APPROVED: 'Đã phê duyệt',
  APPROVAL: 'Cần phê duyệt',
  DENIED: 'Bị từ chối',
};

@Component({
  selector: 'nexa-task-summary',
  imports: [JsonPipe, JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (steps().length || fallbackTool()) {
      <div class="task-wrap nx-glass-subtle">
        <button
          type="button"
          class="task-toggle"
          (click)="expanded.set(!expanded())"
          [attr.aria-expanded]="expanded()">
          <div class="toggle-left">
            <span class="status-dot" [attr.data-tone]="overallTone()" aria-hidden="true"></span>
            <span class="toggle-title">{{ summaryHeadline() }}</span>
          </div>
          <div class="toggle-right">
            @if (progressInfo(); as prog) {
              <span class="toggle-ratio">{{ prog.done }}/{{ prog.total }}</span>
            }
            <jarvis-icon
              [name]="expanded() ? 'chevron-up' : 'chevron-down'"
              [size]="14" />
          </div>
        </button>

        @if (overallTone() === 'running') {
          <div class="task-progress-track" aria-hidden="true">
            <div class="task-progress-fill" [style.width.%]="progressInfo()?.percent ?? 0"></div>
          </div>
        }

        @if (expanded()) {
          <div class="task-body">
            @if (stepStats(); as stats) {
              <div class="task-stats">
                <span>Tổng: {{ stats.total }} bước</span>
                @if (stats.done > 0) {
                  <span>· Hoàn tất: {{ stats.done }}</span>
                }
                @if (stats.running > 0) {
                  <span>· Đang chạy: {{ stats.running }}</span>
                }
                @if (stats.waiting > 0) {
                  <span>· Chờ duyệt: {{ stats.waiting }}</span>
                }
                @if (stats.pending > 0) {
                  <span>· Chờ/bỏ qua: {{ stats.pending }}</span>
                }
                @if (stats.failed > 0) {
                  <span>· Lỗi: {{ stats.failed }}</span>
                }
              </div>
            }

            @for (step of steps(); track step.id) {
              <div class="step-item" [attr.data-tone]="step.stateTone">
                <div class="step-row" [attr.data-tone]="step.stateTone">
                  <span class="step-mark" aria-hidden="true">{{ step.symbol }}</span>
                  <span class="step-text">{{ step.label }}</span>
                  <span class="step-state-pill">{{ step.stateText }}</span>
                </div>
                <div class="step-meta">
                  <span class="step-tool">{{ step.toolLabel }}</span>
                  @if (step.permissionText; as perm) {
                    <span class="step-perm">· {{ perm }}</span>
                  }
                  @if (step.resultSummary; as summary) {
                    <span class="step-summary">· {{ summary }}</span>
                  }
                </div>
                @if (step.errorText; as err) {
                  <p class="step-error">{{ err }}</p>
                }
              </div>
            }

            @if (hasTechnicalEvidence()) {
              <details class="tech-details">
                <summary>Thông tin kỹ thuật</summary>
                @if (fallbackTool(); as t) {
                  <dl class="tech-grid">
                    <div>
                      <dt>Công cụ</dt>
                      <dd class="mono">{{ t.toolCode }}</dd>
                    </div>
                    <div>
                      <dt>Trạng thái</dt>
                      <dd class="mono">{{ t.status }}</dd>
                    </div>
                    @if (t.application?.target; as target) {
                      <div>
                        <dt>Đích thực thi</dt>
                        <dd class="mono">{{ target }}</dd>
                      </div>
                    }
                    @if (processId(); as pid) {
                      <div>
                        <dt>Mã tiến trình (PID)</dt>
                        <dd class="mono">{{ pid }}</dd>
                      </div>
                    }
                    @if (t.errorCode; as code) {
                      <div>
                        <dt>Mã lỗi</dt>
                        <dd class="mono">{{ code }}</dd>
                      </div>
                    }
                  </dl>
                  @if (t.execution?.output; as out) {
                    <pre class="tech-json">{{ out | json }}</pre>
                  }
                } @else if (task(); as tv) {
                  <pre class="tech-json">{{ tv.steps | json }}</pre>
                }
              </details>
            }
          </div>
        }
      </div>
    }
  `,
  styles: `
    .task-wrap {
      max-width: 520px;
      border-radius: 0.875rem;
      overflow: hidden;
      border: 1px solid var(--nx-border-subtle);
    }

    .task-toggle {
      width: 100%;
      padding: 0.62rem 0.9rem;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
      border: 0;
      background: transparent;
      color: var(--nx-text-secondary);
      font-family: var(--nx-font-sans);
      font-size: 0.76rem;
      cursor: pointer;
      transition: background 150ms ease, color 150ms ease;
    }

    .task-toggle:hover {
      background: rgba(255, 255, 255, 0.04);
      color: var(--nx-text);
    }

    .toggle-left {
      display: flex;
      align-items: center;
      gap: 0.55rem;
    }

    .toggle-right {
      display: inline-flex;
      align-items: center;
      gap: 0.45rem;
    }

    .toggle-ratio {
      font-family: var(--nx-font-mono);
      font-size: 0.69rem;
      color: var(--nx-text-muted);
    }

    .task-progress-track {
      height: 2px;
      background: rgba(255, 255, 255, 0.06);
      overflow: hidden;
    }

    .task-progress-fill {
      height: 100%;
      background: linear-gradient(90deg, var(--nx-lavender), var(--nx-cyan));
      transition: width 260ms ease;
    }

    .status-dot {
      width: 6px;
      height: 6px;
      border-radius: 9999px;
      background: var(--nx-lavender);
    }

    .status-dot[data-tone='success'] { background: var(--nx-success); }
    .status-dot[data-tone='partial'],
    .status-dot[data-tone='waiting'] { background: var(--nx-warning); }
    .status-dot[data-tone='error'] { background: var(--nx-danger); }
    .status-dot[data-tone='running'] { background: var(--nx-cyan); }

    .toggle-title {
      font-weight: 520;
    }

    .task-body {
      padding: 0.5rem 0.9rem 0.75rem;
      border-top: 1px solid var(--nx-border-faint);
      display: grid;
      gap: 0.4rem;
    }

    .step-row {
      display: flex;
      align-items: flex-start;
      gap: 0.5rem;
      font-size: 0.76rem;
      line-height: 1.5;
      color: var(--nx-text-secondary);
    }

    .step-row[data-tone='success'] { color: rgba(52, 211, 153, 0.92); }
    .step-row[data-tone='partial'],
    .step-row[data-tone='waiting'] { color: rgba(251, 191, 36, 0.92); }
    .step-row[data-tone='error'] { color: rgba(248, 113, 113, 0.92); }
    .step-row[data-tone='running'] { color: var(--nx-cyan); }

    .step-mark {
      width: 14px;
      text-align: center;
      flex-shrink: 0;
    }

    .task-stats {
      display: flex;
      flex-wrap: wrap;
      gap: 0.35rem;
      font-size: 0.7rem;
      color: var(--nx-text-muted);
      padding-bottom: 0.25rem;
      border-bottom: 1px solid var(--nx-border-faint);
    }

    .step-item {
      display: grid;
      gap: 0.16rem;
    }

    .step-text {
      flex: 1;
      min-width: 0;
    }

    .step-state-pill {
      font-size: 0.65rem;
      padding: 0.08rem 0.38rem;
      border-radius: 9999px;
      background: rgba(255, 255, 255, 0.06);
      color: var(--nx-text-muted);
      white-space: nowrap;
      flex-shrink: 0;
    }

    .step-meta {
      padding-left: 1.35rem;
      display: flex;
      flex-wrap: wrap;
      gap: 0.3rem;
      font-size: 0.69rem;
      color: var(--nx-text-muted);
    }

    .step-error {
      margin: 0;
      padding-left: 1.35rem;
      font-size: 0.69rem;
      color: #fca5a5;
    }

    .tech-details {
      margin-top: 0.35rem;
      padding-top: 0.45rem;
      border-top: 1px solid var(--nx-border-faint);
      font-size: 0.73rem;
      color: var(--nx-text-muted);
    }

    .tech-details summary {
      cursor: pointer;
      color: var(--nx-text-muted);
    }

    .tech-details summary:hover {
      color: var(--nx-text-secondary);
    }

    .tech-grid {
      margin: 0.5rem 0 0;
      display: grid;
      gap: 0.3rem;
    }

    .tech-grid > div {
      display: flex;
      justify-content: space-between;
      gap: 0.75rem;
    }

    .tech-grid dt {
      color: var(--nx-text-muted);
    }

    .tech-grid dd {
      margin: 0;
      color: var(--nx-text-secondary);
      text-align: right;
      overflow-wrap: anywhere;
    }

    .mono {
      font-family: var(--nx-font-mono);
      font-size: 0.7rem;
    }

    .tech-json {
      margin: 0.45rem 0 0;
      padding: 0.55rem;
      border-radius: 0.5rem;
      background: rgba(9, 10, 14, 0.8);
      border: 1px solid var(--nx-border-faint);
      font-family: var(--nx-font-mono);
      font-size: 0.68rem;
      overflow-x: auto;
      color: var(--nx-text-secondary);
    }
  `,
})
export class NexaTaskSummaryComponent {
  readonly task = input<TaskView | null>(null);
  readonly fallbackTool = input<ToolRequest | null>(null);

  readonly expanded = signal(false);

  readonly steps = computed<SummaryStep[]>(() => {
    const t = this.task();
    if (t?.steps?.length) {
      return t.steps.map((s) => this.mapTaskStep(s));
    }
    const req = this.fallbackTool();
    if (!req) return [];
    return [this.mapToolStep(req)];
  });

  readonly overallTone = computed<SummaryStep['stateTone']>(() => {
    const list = this.steps();
    if (list.some((s) => s.stateTone === 'waiting')) return 'waiting';
    if (list.some((s) => s.stateTone === 'running')) return 'running';
    if (list.some((s) => s.stateTone === 'partial')) return 'partial';
    if (list.some((s) => s.stateTone === 'error')) return 'error';
    if (list.length && list.every((s) => s.stateTone === 'success')) return 'success';
    return 'pending';
  });

  readonly summaryHeadline = computed(() => {
    const count = this.steps().length || 1;
    const tone = this.overallTone();
    if (tone === 'waiting') return `Đang chờ xác nhận · ${count} bước`;
    if (tone === 'running') return `Đang thực thi · ${count} bước`;
    if (tone === 'partial') return `Hoàn tất một phần · ${count} bước`;
    if (tone === 'error') return `Tác vụ chưa hoàn tất · ${count} bước`;
    return `Chi tiết tác vụ · ${count} bước`;
  });

  readonly progressInfo = computed(() => {
    const list = this.steps();
    if (list.length <= 1 && this.overallTone() !== 'running') return null;
    const total = list.length || 1;
    const done = list.filter((s) => s.stateTone === 'success').length;
    const percent = Math.max(18, Math.round((done / total) * 100));
    return { done, total, percent };
  });

  readonly stepStats = computed(() => {
    const list = this.steps();
    if (!list.length) return null;
    const done = list.filter((s) => s.stateTone === 'success').length;
    const running = list.filter((s) => s.stateTone === 'running').length;
    const waiting = list.filter((s) => s.stateTone === 'waiting').length;
    const failed = list.filter((s) => s.stateTone === 'error' || s.stateTone === 'partial').length;
    const pending = list.length - done - running - waiting - failed;
    return { total: list.length, done, running, waiting, pending, failed };
  });

  readonly processId = computed(() => {
    const req = this.fallbackTool();
    const out = req?.execution?.output;
    if (!out) return null;
    const val = out['processId'] ?? out['launchPid'];
    return val !== undefined && val !== null ? String(val) : null;
  });

  readonly hasTechnicalEvidence = computed(() =>
    Boolean(this.fallbackTool() || this.task()?.steps?.length),
  );

  private mapTaskStep(s: TaskStepView): SummaryStep {
    const res = s.verifiedResult ?? {};
    const args = s.arguments ?? {};
    const state = s.state;
    const tone = this.stepTone(state, s.errorCode);
    const symbol =
      tone === 'success'
        ? '✓'
        : tone === 'running'
          ? '●'
          : tone === 'partial' || tone === 'waiting'
            ? '!'
            : tone === 'error'
              ? '✕'
              : '○';
    const toolLabel = toolTitleByCode(s.code);
    const stateText = this.stepStateText(state, tone);
    const permissionText = s.permission ? PERMISSION_LABELS[s.permission] ?? s.permission : null;
    const errorText = s.errorCode ? toolError(s.errorCode) : null;

    if (s.code === 'youtube_entities') {
      const status = String(res['status'] ?? '');
      const videos = Array.isArray(res['videos']) ? res['videos'] : [];
      const channel = res['channel'] as Record<string, unknown> | undefined;
      const channelTitle = typeof channel?.['title'] === 'string' ? channel['title'] : '';
      let label =
        tone === 'running'
          ? 'Đang tìm kiếm và quan sát kết quả trên YouTube...'
          : tone === 'success'
            ? status === 'NOT_FOUND'
              ? 'Tìm trên YouTube (không có kết quả phù hợp)'
              : status === 'AMBIGUOUS_CHANNEL'
                ? 'Tìm kênh YouTube (nhiều kênh trùng tên)'
                : channelTitle
                  ? `Đã xác minh kênh “${channelTitle}” trên YouTube`
                  : 'Đã tìm và xác minh kết quả trên YouTube'
            : 'Tìm kiếm và quan sát kết quả trên YouTube';
      let resultSummary: string | null = null;
      if (tone === 'success' && status === 'FOUND') {
        resultSummary = videos.length ? `Quan sát được ${videos.length} video công khai` : 'Đã xác minh kết quả';
      } else if (typeof args['query'] === 'string' && args['query']) {
        resultSummary = `Từ khóa: “${args['query']}”`;
      }
      return { id: s.id, code: s.code, toolLabel, label, stateTone: tone, stateText, permissionText, resultSummary, errorText, symbol };
    }

    if (s.code === 'youtube_find') {
      return {
        id: s.id,
        code: s.code,
        toolLabel,
        label: tone === 'success' ? 'Đã tìm và chọn video phù hợp' : 'Tìm video mục tiêu',
        stateTone: tone,
        stateText,
        permissionText,
        resultSummary: typeof res['url'] === 'string' ? 'Đã lấy liên kết video' : null,
        errorText,
        symbol,
      };
    }

    if (s.code === 'browser_open_in' || s.code === 'browser_open_url') {
      const rawBrowser = String(res['browser'] ?? args['browser'] ?? '');
      const browser = BROWSER_NAMES[rawBrowser] ?? (rawBrowser || 'trình duyệt');
      const selectedTitle = typeof res['_selectedTitle'] === 'string' ? res['_selectedTitle'] : null;
      const urlOnly = res['launchPid'] !== undefined && res['playbackVerified'] !== true;
      let label: string;
      if (tone === 'success') {
        if (selectedTitle) {
          label = urlOnly ? `Đã gửi video “${selectedTitle}” tới ${browser}` : `Đã mở video “${selectedTitle}” trên ${browser}`;
        } else {
          label = urlOnly ? `Đã gửi liên kết tới ${browser}` : `Đã mở đúng trang trên ${browser}`;
        }
      } else if (tone === 'running') {
        label = `Đang mở kết quả trên ${browser}...`;
      } else {
        label = `Mở liên kết trên ${browser}`;
      }
      const resultSummary =
        tone === 'success'
          ? res['launchPid'] !== undefined
            ? `Khởi chạy trình duyệt thường (${browser})`
            : res['tabId']
              ? `Mở trong trình duyệt quản lý (${browser})`
              : null
          : null;
      return { id: s.id, code: s.code, toolLabel, label, stateTone: tone, stateText, permissionText, resultSummary, errorText, symbol };
    }

    if (s.code === 'youtube_media') {
      const pbState = String(res['state'] ?? '');
      if (pbState === 'PLAYING_VERIFIED' || pbState === 'RESUMED_VERIFIED') {
        return { id: s.id, code: s.code, toolLabel, label: 'Đã xác minh video đang phát', stateTone: 'success', stateText, permissionText, resultSummary: null, errorText: null, symbol: '✓' };
      }
      if (s.errorCode || pbState === 'PLAYBACK_NOT_VERIFIED') {
        return {
          id: s.id,
          code: s.code,
          toolLabel,
          label: 'Đã mở trang nhưng chưa thể xác minh playback',
          stateTone: 'partial',
          stateText: 'Chưa xác minh đầy đủ',
          permissionText,
          resultSummary: null,
          errorText,
          symbol: '!',
        };
      }
    }

    if (s.code === 'open_application') {
      return {
        id: s.id,
        code: s.code,
        toolLabel,
        label: tone === 'success' ? 'Đã mở đúng ứng dụng trên Windows' : 'Khởi chạy ứng dụng',
        stateTone: tone,
        stateText,
        permissionText,
        resultSummary: null,
        errorText,
        symbol,
      };
    }

    return {
      id: s.id,
      code: s.code,
      toolLabel,
      label: toolLabel,
      stateTone: tone,
      stateText,
      permissionText,
      resultSummary: null,
      errorText,
      symbol,
    };
  }

  private mapToolStep(req: ToolRequest): SummaryStep {
    const tone: SummaryStep['stateTone'] =
      req.status === 'SUCCEEDED'
        ? req.execution?.output?.['playbackState'] === 'PLAYBACK_NOT_VERIFIED'
          ? 'partial'
          : 'success'
        : req.status === 'PENDING_APPROVAL'
          ? 'waiting'
          : req.status === 'RUNNING' || req.status === 'QUEUED'
            ? 'running'
            : 'error';
    const symbol = tone === 'success' ? '✓' : tone === 'partial' || tone === 'waiting' ? '!' : tone === 'error' ? '✕' : '•';
    const toolLabel = toolName(req);
    return {
      id: req.id,
      code: req.toolCode,
      toolLabel,
      label: req.application?.name ? `${toolLabel}: ${req.application.name}` : toolLabel,
      stateTone: tone,
      stateText: this.stepStateText(req.status, tone),
      permissionText: req.trusted ? 'Quyền tin cậy' : req.approval?.status === 'APPROVED' ? 'Đã phê duyệt' : null,
      resultSummary: null,
      errorText: req.errorCode ? toolError(req.errorCode) : null,
      symbol,
    };
  }

  private stepStateText(state: string, tone: SummaryStep['stateTone']): string {
    if (tone === 'partial') return 'Chưa xác minh đầy đủ';
    switch (state) {
      case 'SUCCEEDED': return 'Hoàn tất';
      case 'RUNNING':
      case 'EXECUTING': return 'Đang thực hiện';
      case 'WAITING_APPROVAL':
      case 'WAITING_FOR_APPROVAL':
      case 'PENDING_APPROVAL': return 'Chờ xác nhận';
      case 'READY':
      case 'QUEUED': return 'Chờ thực thi';
      case 'SKIPPED': return 'Đã bỏ qua';
      case 'CANCELLED': return 'Đã hủy';
      case 'DENIED': return 'Đã từ chối';
      case 'FAILED': return 'Thất bại';
      case 'REQUIRES_RECONCILIATION': return 'Chưa rõ kết quả';
      default: return state;
    }
  }

  private stepTone(state: string, errorCode: string | null): SummaryStep['stateTone'] {
    if (
      errorCode &&
      ['PLAYBACK_NOT_VERIFIED', 'PLAYBACK_BLOCKED', 'PLAYBACK_TIMEOUT', 'TARGET_CLOSED'].includes(errorCode)
    ) {
      return 'partial';
    }
    if (state === 'SUCCEEDED') return 'success';
    if (state === 'WAITING_APPROVAL' || state === 'WAITING_FOR_APPROVAL' || state === 'PENDING_APPROVAL') return 'waiting';
    if (state === 'EXECUTING' || state === 'RUNNING') return 'running';
    if (state === 'FAILED' || state === 'DENIED' || state === 'CANCELLED' || state === 'REQUIRES_RECONCILIATION') return 'error';
    return 'pending';
  }
}
