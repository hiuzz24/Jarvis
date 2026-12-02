import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

import type { AmbientSurfaceState } from './ambient-model';
import type { AmbientStepProgress } from './ambient-shell';

@Component({
  selector: 'nexa-ambient-status',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (state()) {
      @case ('idle') {
        <p class="surface-copy line-clamp-1" data-ambient-drag-zone>“Hey Nexa” — Sẵn sàng hỗ trợ bạn.</p>
      }

      @case ('thinking') {
        <p class="surface-copy line-clamp-1" data-ambient-drag-zone>Đang phân tích ngữ cảnh...</p>
        <div class="activity-bar" [attr.data-reduced]="reduced()" aria-hidden="true">
          <div class="activity-fill indeterminate"></div>
        </div>
      }

      @case ('executing') {
        <p class="surface-copy line-clamp-1" data-ambient-drag-zone>{{ execLabel() }}</p>
        <div class="activity-bar" [attr.data-reduced]="reduced()" aria-hidden="true">
          <div
            class="activity-fill"
            [class.indeterminate]="!stepProgress()"
            [style.width.%]="stepProgress()?.percent ?? 55"></div>
        </div>
        <p class="surface-sub line-clamp-1" data-ambient-drag-zone>{{ execSubtext() }}</p>
      }

      @case ('completion') {
        <p class="surface-copy line-clamp-2" data-ambient-drag-zone>{{ outcomeHeadline() }}</p>
        <div class="surface-actions" data-no-ambient-drag (mousedown)="$event.stopPropagation()">
          <button type="button" class="pill-mini-btn" (click)="dismissOutcome.emit()">Xong</button>
        </div>
      }

      @case ('partial') {
        <p class="surface-copy line-clamp-2" data-ambient-drag-zone>{{ partialMessage() }}</p>
        <div class="surface-actions" data-no-ambient-drag (mousedown)="$event.stopPropagation()">
          <button type="button" class="link-muted" (click)="dismissOutcome.emit()">Bỏ qua</button>
          <button type="button" class="pill-mini-btn" (click)="openWorkspace.emit()">
            Mở Workspace
          </button>
        </div>
      }

      @case ('error') {
        <p class="surface-copy line-clamp-2" data-ambient-drag-zone>{{ errorMessage() }}</p>
        <div class="surface-actions" data-no-ambient-drag (mousedown)="$event.stopPropagation()">
          <button type="button" class="link-muted" (click)="openWorkspace.emit()">Workspace</button>
          <button type="button" class="pill-mini-btn" (click)="retryVoice.emit()">Thử lại</button>
        </div>
      }

      @case ('offline') {
        <p class="surface-copy line-clamp-2" data-ambient-drag-zone>{{ offlineMessage() }}</p>
        <div class="surface-actions" data-no-ambient-drag (mousedown)="$event.stopPropagation()">
          <button type="button" class="pill-mini-btn" (click)="openWorkspace.emit()">
            Mở Workspace
          </button>
        </div>
      }

      @default {
        <p class="surface-copy line-clamp-1" data-ambient-drag-zone>Đang đồng bộ trạng thái trợ lý…</p>
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--nx-space-1);
      min-width: 0;
    }

    .surface-copy {
      margin: 0;
      font-size: var(--nx-text-sm);
      line-height: 1.38;
      font-weight: 500;
      color: var(--nx-text-strong);
      overflow-wrap: anywhere;
    }

    .surface-sub {
      margin: 0;
      font-size: var(--nx-text-xs);
      line-height: 1.3;
      color: var(--nx-muted);
    }

    .surface-actions {
      display: flex;
      justify-content: flex-end;
      align-items: center;
      gap: var(--nx-space-2);
      padding-top: 2px;
    }

    .activity-bar {
      height: 3px;
      border-radius: 9999px;
      background: var(--nx-control-bg);
      overflow: hidden;
    }

    .activity-fill {
      height: 100%;
      border-radius: 9999px;
      background: linear-gradient(90deg, var(--nx-accent), var(--nx-info));
      transition: width var(--nx-dur-4) var(--nx-ease);
    }

    .activity-fill.indeterminate {
      width: 55%;
      opacity: 0.85;
    }

    .activity-bar[data-reduced='true'] .activity-fill {
      transition: none;
    }

    .pill-mini-btn {
      border: 1px solid var(--nx-border);
      border-radius: var(--nx-radius-sm);
      padding: 3px var(--nx-space-2);
      background: var(--nx-accent-subtle);
      color: var(--nx-text-strong);
      font-size: var(--nx-text-xs);
      font-weight: 500;
      white-space: nowrap;
      flex-shrink: 0;
      cursor: pointer;
    }

    .pill-mini-btn:hover:not(:disabled) {
      background: var(--nx-control-hover);
    }

    .link-muted {
      border: 0;
      border-radius: var(--nx-radius-sm);
      background: transparent;
      padding: 2px var(--nx-space-1);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
      white-space: nowrap;
      cursor: pointer;
    }

    .link-muted:hover {
      color: var(--nx-text-strong);
    }

    .pill-mini-btn:focus-visible,
    .link-muted:focus-visible {
      outline: var(--nx-focus);
      outline-offset: 2px;
    }

    .line-clamp-1 {
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .line-clamp-2 {
      display: -webkit-box;
      -webkit-box-orient: vertical;
      -webkit-line-clamp: 2;
      overflow: hidden;
    }

    @media (forced-colors: active) {
      .activity-fill {
        background: Highlight;
      }

      .pill-mini-btn {
        background: ButtonFace;
        color: ButtonText;
        border-color: ButtonBorder;
      }
    }
  `,
})
export class AmbientStatusComponent {
  readonly state = input.required<AmbientSurfaceState>();
  readonly reduced = input<boolean>(false);
  readonly stepProgress = input<AmbientStepProgress | null>(null);
  readonly execLabel = input<string>('Đang xử lý yêu cầu');
  readonly execSubtext = input<string>('Tác vụ đang chạy trên Windows Agent');
  readonly outcomeHeadline = input<string>('Đã hoàn tất yêu cầu');
  readonly partialMessage = input<string>('Yêu cầu chỉ hoàn tất một phần.');
  readonly errorMessage = input<string>('Không thể hoàn tất yêu cầu vừa rồi.');
  readonly offlineMessage = input<string>('Thiết bị Windows Agent hiện chưa sẵn sàng.');

  readonly dismissOutcome = output<void>();
  readonly openWorkspace = output<void>();
  readonly retryVoice = output<void>();
}
