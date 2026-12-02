import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';

import { modelDisplayName } from '../../../core/services/chat-service';
import { WorkspaceState } from '../../../core/services/workspace-state';
import { NexaSettingsRowComponent } from '../../../shared/ui/nexa-settings-row';
import { CloudConsentPanel } from '../cloud-consent-panel';
import { GeminiSettings } from '../gemini-settings';

@Component({
  selector: 'nexa-settings-ai',
  imports: [CloudConsentPanel, GeminiSettings, NexaSettingsRowComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="section-stack" lang="vi" aria-label="AI và mô hình">
      <nexa-cloud-consent-panel />
      <jarvis-gemini-settings />

      <div class="settings-card">
        <div class="card-head">
          <h3>Alibaba Qwen &amp; Danh mục mô hình máy chủ</h3>
          <p class="card-sub">Trạng thái khả dụng được đồng bộ trực tiếp từ cấu hình máy chủ NEXA.</p>
        </div>

        @for (p of qwenAndMockProviders(); track p.model) {
          <nexa-settings-row
            [title]="modelLabel(p.model)"
            [description]="p.id === 'mock' ? 'Mô hình phát triển nội bộ' : 'Alibaba Cloud Qwen'"
            [badge]="p.available ? 'Khả dụng' : 'Chưa khả dụng'"
            [badgeTone]="p.available ? 'success' : 'warning'">
            @if (p.model === state.defaultModel()) {
              <span class="j-badge info">Mặc định</span>
            }
          </nexa-settings-row>
        } @empty {
          <p class="muted-note">Đang tải danh sách nhà cung cấp từ máy chủ…</p>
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

    .card-head h3 {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-md);
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .card-sub {
      margin: var(--nx-space-1) 0 0;
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }

    .muted-note {
      margin: 0;
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }

    @media (forced-colors: active) {
      .settings-card {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class SettingsAiSection {
  readonly state = inject(WorkspaceState);
  readonly qwenAndMockProviders = computed(() =>
    this.state.providers().filter((p) => p.id !== 'gemini'),
  );

  modelLabel(model: string): string {
    return modelDisplayName(model);
  }
}
