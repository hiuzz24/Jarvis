import { ChangeDetectionStrategy, Component, computed, input, signal } from '@angular/core';

import {
  buildTaskSummaryModel,
  TaskStepIcon,
  TaskTone,
} from '../core/chat/task-summary-model';
import { ToolRequest } from '../core/models/tool';
import { TaskView } from '../core/services/chat-service';
import { VisionComponent } from './ui/vision';
import { recoveryGuide } from './recovery';
import { JarvisIcon, JarvisIconName } from './icon';

@Component({
  selector: 'nexa-task-summary',
  imports: [JarvisIcon,VisionComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (guide(); as hint) {
      <aside role="status">
        <p>{{hint.message}}</p>
        @if (hint.preset; as preset) {
          <button class="nx-btn secondary sm" type="button" (click)="showGuide.set(task()?.id)">Kiểm tra cửa sổ hoặc hỏi Vision</button>
          @if (showGuide() && showGuide()===task()?.id) {
            <nexa-vision [initialPreset]="preset" [initialBrowser]="hint.browser" (dismissed)="showGuide.set(undefined)" />
          }
        }
      </aside>
    }
    @if (model().hasContent) {
      <section
        class="task-block"
        [attr.data-tone]="model().overallTone"
        [attr.data-done]="model().isDone"
        aria-label="Khối tác vụ">
        <button
          type="button"
          class="task-toggle"
          (click)="toggleExpanded()"
          [attr.aria-expanded]="expanded()">
          <span class="toggle-left">
            <span class="task-lead-icon" [attr.data-tone]="model().overallTone" aria-hidden="true">
              <jarvis-icon [name]="iconName(model().overallIcon)" [size]="14" />
            </span>
            <span class="toggle-title">{{ model().headline }}</span>
          </span>

          <span class="toggle-right">
            @if (model().progress; as prog) {
              <span class="toggle-ratio">{{ prog.done }}/{{ prog.total }}</span>
            }
            <jarvis-icon [name]="expanded() ? 'chevron-up' : 'chevron-down'" [size]="14" />
          </span>
        </button>

        @if (!model().isDone && model().overallTone === 'info') {
          <div class="task-progress-track" aria-hidden="true">
            <div
              class="task-progress-fill"
              [style.width.%]="model().progress?.percent ?? 40"></div>
          </div>
        }

        @if (!expanded() && model().collapsedAlerts.length > 0) {
          <div class="collapsed-alerts" role="status">
            @for (alert of model().collapsedAlerts; track alert.message) {
              <div class="collapsed-alert" [attr.data-tone]="alert.tone">
                <jarvis-icon [name]="alert.tone === 'danger' ? 'x' : 'alert'" [size]="13" />
                <span>{{ alert.message }}</span>
              </div>
            }
          </div>
        }

        @if (expanded()) {
          <div class="task-body">
            <div class="step-timeline" role="list" aria-label="Các bước thực hiện">
              @for (step of model().steps; track step.id) {
                <div class="step-item" role="listitem" [attr.data-tone]="step.tone">
                  <div class="step-row">
                    <span class="step-icon" [attr.data-tone]="step.tone" aria-hidden="true">
                      <jarvis-icon [name]="iconName(step.icon)" [size]="14" />
                    </span>
                    <span class="step-sentence">{{ step.sentence }}</span>
                    <span class="step-pill" [attr.data-tone]="step.tone">{{ step.stateLabel }}</span>
                  </div>

                  @if (step.permissionLabel || step.metaNote) {
                    <div class="step-meta">
                      @if (step.permissionLabel; as perm) {
                        <span>{{ perm }}</span>
                      }
                      @if (step.permissionLabel && step.metaNote) {
                        <span aria-hidden="true">·</span>
                      }
                      @if (step.metaNote; as note) {
                        <span>{{ note }}</span>
                      }
                    </div>
                  }

                  @if (step.alertMessage; as msg) {
                    <p
                      class="step-alert"
                      [attr.data-tone]="step.alertTone ?? 'warn'"
                      [attr.role]="step.alertTone === 'danger' ? 'alert' : null">
                      {{ msg }}
                    </p>
                  }
                </div>
              }
            </div>
            @if (model().technicalDetails; as tech) {
              <details class="tech-details">
                <summary>Chi tiết kỹ thuật</summary>
                @if (tech.fields.length) {
                  <dl class="tech-grid">
                    @for (field of tech.fields; track field.label) {
                      <div>
                        <dt>{{ field.label }}</dt>
                        <dd class="mono">{{ field.value }}</dd>
                      </div>
                    }
                  </dl>
                }
                @if (tech.rawJson; as jsonText) {
                  <pre class="tech-json">{{ jsonText }}</pre>
                }
              </details>
            }
          </div>
        }
      </section>
    }
  `,
  styles: `
    .task-block {
      max-width: 580px;
      border-radius: var(--nx-radius-lg);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-raised);
      overflow: hidden;
    }

    .task-block[data-tone='danger'] {
      border-color: var(--nx-border);
    }

    .task-toggle {
      width: 100%;
      padding: var(--nx-space-2) var(--nx-space-3);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--nx-space-3);
      border: 0;
      background: transparent;
      color: var(--nx-text);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-sm);
      cursor: pointer;
      text-align: left;
      transition: background var(--nx-dur-2) var(--nx-ease);
    }

    .task-toggle:hover {
      background: var(--nx-bg-subtle);
    }

    .toggle-left {
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
      min-width: 0;
    }

    .task-lead-icon {
      width: 22px;
      height: 22px;
      border-radius: var(--nx-radius-sm);
      display: inline-grid;
      place-items: center;
      flex-shrink: 0;
      background: var(--nx-bg-subtle);
      color: var(--nx-muted);
    }

    .task-lead-icon[data-tone='ok'] {
      background: var(--nx-ok-subtle);
      color: var(--nx-ok);
    }

    .task-lead-icon[data-tone='info'] {
      background: var(--nx-info-subtle);
      color: var(--nx-info);
    }

    .task-lead-icon[data-tone='warn'] {
      background: var(--nx-warn-subtle);
      color: var(--nx-warn);
    }

    .task-lead-icon[data-tone='danger'] {
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
    }

    .toggle-title {
      font-weight: 500;
      color: var(--nx-text-strong);
      overflow-wrap: anywhere;
    }

    .toggle-right {
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-2);
      color: var(--nx-muted);
      flex-shrink: 0;
    }

    .toggle-ratio {
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .task-progress-track {
      height: 2px;
      background: var(--nx-bg-subtle);
      overflow: hidden;
    }

    .task-progress-fill {
      height: 100%;
      background: var(--nx-info);
      transition: width var(--nx-dur-4) var(--nx-ease);
    }

    .collapsed-alerts {
      display: grid;
      gap: var(--nx-space-1);
      padding: var(--nx-space-2) var(--nx-space-3);
      border-top: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-subtle);
    }

    .collapsed-alert {
      display: flex;
      align-items: flex-start;
      gap: var(--nx-space-2);
      font-size: 13px;
      line-height: 1.55;
      color: var(--nx-warn);
    }

    .collapsed-alert[data-tone='danger'] {
      color: var(--nx-danger);
    }

    .task-body {
      padding: var(--nx-space-2) var(--nx-space-3) var(--nx-space-3);
      border-top: 1px solid var(--nx-border-subtle);
      display: grid;
      gap: var(--nx-space-2);
    }

    .step-timeline { display: grid; gap: 5px; min-width: 0; }
    .step-item:not(:last-child)::before {
      content: '';
      position: absolute;
      inset: 23px auto -7px 6.5px;
      width: 1px;
      background: var(--nx-border-active);
    }

    .step-item {
      position: relative;
      display: grid;
      gap: 2px;
      padding: var(--nx-space-1) 0;
    }

    .step-row {
      display: flex;
      align-items: flex-start;
      gap: var(--nx-space-2);
      font-size: var(--nx-text-sm);
      line-height: 1.45;
      color: var(--nx-text);
    }

    .step-icon {
      margin-top: 2px;
      display: inline-flex;
      flex-shrink: 0;
      color: var(--nx-muted);
    }

    .step-icon[data-tone='ok'] { color: var(--nx-ok); }
    .step-icon[data-tone='info'] { color: var(--nx-info); }
    .step-icon[data-tone='warn'] { color: var(--nx-warn); }
    .step-icon[data-tone='danger'] { color: var(--nx-danger); }

    .step-sentence {
      flex: 1;
      min-width: 0;
      overflow-wrap: anywhere;
    }

    .step-pill {
      padding: 1px var(--nx-space-2);
      border-radius: 9999px;
      font-size: var(--nx-text-xs);
      font-weight: 500;
      white-space: nowrap;
      flex-shrink: 0;
      background: var(--nx-bg-subtle);
      color: var(--nx-muted);
    }

    .step-pill[data-tone='ok'] {
      background: var(--nx-ok-subtle);
      color: var(--nx-ok);
    }

    .step-pill[data-tone='info'] {
      background: var(--nx-info-subtle);
      color: var(--nx-info);
    }

    .step-pill[data-tone='warn'] {
      background: var(--nx-warn-subtle);
      color: var(--nx-warn);
    }

    .step-pill[data-tone='danger'] {
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
    }

    .step-meta {
      padding-left: var(--nx-space-6);
      display: flex;
      flex-wrap: wrap;
      gap: var(--nx-space-1);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .step-alert {
      margin: 2px 0 0;
      padding: var(--nx-space-1) var(--nx-space-2);
      margin-left: var(--nx-space-6);
      border-radius: var(--nx-radius-sm);
      font-size: var(--nx-text-xs);
      line-height: 1.45;
      background: var(--nx-warn-subtle);
      color: var(--nx-warn);
    }

    .step-alert[data-tone='danger'] {
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
    }

    .tech-details {
      margin-top: var(--nx-space-1);
      padding-top: var(--nx-space-2);
      border-top: 1px solid var(--nx-border-subtle);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .tech-details summary {
      cursor: pointer;
      color: var(--nx-muted);
      font-weight: 500;
    }

    .tech-details summary:hover {
      color: var(--nx-text-strong);
    }

    .tech-grid {
      margin: var(--nx-space-2) 0 0;
      display: grid;
      gap: var(--nx-space-1);
    }

    .tech-grid > div {
      display: flex;
      justify-content: space-between;
      gap: var(--nx-space-3);
    }

    .tech-grid dt {
      color: var(--nx-muted);
    }

    .tech-grid dd {
      margin: 0;
      color: var(--nx-text);
      text-align: right;
      overflow-wrap: anywhere;
    }

    .mono {
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-xs);
    }

    .tech-json {
      margin: var(--nx-space-2) 0 0;
      padding: var(--nx-space-2);
      border-radius: var(--nx-radius-sm);
      background: var(--nx-input-bg);
      border: 1px solid var(--nx-border-subtle);
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-xs);
      overflow-x: auto;
      color: var(--nx-text);
      max-height: 220px;
    }

    @media (forced-colors: active) {
      .task-block,
      .step-pill,
      .tech-json {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class NexaTaskSummaryComponent {
  readonly showGuide=signal<string|undefined>(undefined);
  readonly guide=computed(()=>recoveryGuide(this.task()));
  readonly task = input<TaskView | null>(null);
  readonly fallbackTool = input<ToolRequest | null>(null);
  readonly turnErrorCode = input<string | null>(null);

  private readonly manualExpanded = signal<{ key: string; value: boolean } | null>(null);

  private readonly entityKey = computed(() => {
    const t = this.task();
    if (t) return `task:${t.id}`;
    const f = this.fallbackTool();
    return f ? `tool:${f.id}` : 'none';
  });

  readonly model = computed(() =>
    buildTaskSummaryModel({
      task: this.task(),
      fallbackTool: this.fallbackTool(),
      turnErrorCode: this.turnErrorCode(),
    }),
  );

  readonly expanded = computed(() => {
    const manual = this.manualExpanded();
    if (manual && manual.key === this.entityKey()) {
      return manual.value;
    }
    return this.model().defaultExpanded;
  });

  toggleExpanded(): void {
    this.manualExpanded.set({ key: this.entityKey(), value: !this.expanded() });
  }

  iconName(icon: TaskStepIcon): JarvisIconName {
    switch (icon) {
      case 'check':
        return 'check';
      case 'play':
        return 'play';
      case 'shield':
        return 'shield';
      case 'alert':
        return 'alert';
      case 'x':
        return 'x';
      default:
        return 'clock';
    }
  }
}
