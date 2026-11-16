import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

import { AiVisualState } from '../core/services/workspace-state';

const STATE_LABELS: Record<AiVisualState, string> = {
  idle: 'Sẵn sàng',
  thinking: 'Đang suy nghĩ',
  executing: 'Đang thực thi công cụ',
  speaking: 'Đang phản hồi giọng nói',
  offline: 'Agent ngoại tuyến',
  error: 'Cần kiểm tra',
};

@Component({
  selector: 'jarvis-ai-orb',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="orb-wrap" [class.sm]="size() === 'sm'" [attr.data-state]="state()" [attr.aria-label]="label()">
      <div class="ring outer"></div>
      <div class="ring inner"></div>
      <div class="core">
        @if (state() === 'speaking') {
          <div class="waveform" aria-hidden="true">
            <span></span><span></span><span></span><span></span><span></span>
          </div>
        } @else {
          <div class="core-dot" aria-hidden="true"></div>
        }
      </div>
    </div>
  `,
  styles: `
    :host {
      display: inline-flex;
      align-items: center;
      justify-content: center;
    }

    .orb-wrap {
      position: relative;
      width: 112px;
      height: 112px;
      display: grid;
      place-items: center;
      contain: layout style;
    }

    .orb-wrap.sm {
      width: 44px;
      height: 44px;
    }

    .ring {
      position: absolute;
      inset: 0;
      border-radius: 50%;
      border: 1.5px solid rgba(56, 189, 248, 0.25);
      pointer-events: none;
    }

    .ring.inner {
      inset: 14px;
      border-style: dashed;
      border-color: rgba(139, 92, 246, 0.35);
    }

    .sm .ring.inner {
      inset: 6px;
    }

    .core {
      width: 58px;
      height: 58px;
      border-radius: 50%;
      display: grid;
      place-items: center;
      background: radial-gradient(circle at 35% 30%, rgba(56, 189, 248, 0.35), rgba(139, 92, 246, 0.18) 65%, rgba(14, 22, 36, 0.95));
      border: 1px solid rgba(56, 189, 248, 0.45);
      box-shadow: 0 0 28px rgba(56, 189, 248, 0.16);
    }

    .sm .core {
      width: 24px;
      height: 24px;
      box-shadow: 0 0 12px rgba(56, 189, 248, 0.15);
    }

    .core-dot {
      width: 14px;
      height: 14px;
      border-radius: 50%;
      background: var(--accent-primary);
      box-shadow: 0 0 14px rgba(56, 189, 248, 0.7);
    }

    .sm .core-dot {
      width: 7px;
      height: 7px;
    }

    .orb-wrap[data-state='idle'] .outer {
      animation: orb-breathe 4s ease-in-out infinite;
    }

    .orb-wrap[data-state='thinking'] .outer,
    .orb-wrap[data-state='executing'] .outer {
      border-top-color: var(--accent-primary);
      border-right-color: var(--accent-secondary);
      animation: orb-spin 2.2s linear infinite;
    }

    .orb-wrap[data-state='thinking'] .inner,
    .orb-wrap[data-state='executing'] .inner {
      animation: orb-spin-reverse 3.2s linear infinite;
    }

    .orb-wrap[data-state='speaking'] .core {
      border-color: var(--accent-primary);
      box-shadow: 0 0 32px rgba(56, 189, 248, 0.32);
    }

    .orb-wrap[data-state='offline'] .core,
    .orb-wrap[data-state='error'] .core {
      background: radial-gradient(circle at 35% 30%, rgba(251, 191, 36, 0.2), rgba(14, 22, 36, 0.95));
      border-color: rgba(251, 191, 36, 0.45);
      box-shadow: none;
    }

    .orb-wrap[data-state='offline'] .core-dot {
      background: var(--warning);
      box-shadow: none;
    }

    .orb-wrap[data-state='error'] .core {
      background: radial-gradient(circle at 35% 30%, rgba(248, 113, 113, 0.25), rgba(14, 22, 36, 0.95));
      border-color: rgba(248, 113, 113, 0.5);
    }

    .orb-wrap[data-state='error'] .core-dot {
      background: var(--danger);
      box-shadow: none;
    }

    .waveform {
      display: flex;
      align-items: center;
      gap: 3px;
      height: 22px;
    }

    .sm .waveform {
      gap: 2px;
      height: 12px;
    }

    .waveform span {
      width: 3px;
      height: 8px;
      border-radius: 99px;
      background: var(--accent-primary);
      animation: wave-bar 0.85s ease-in-out infinite;
    }

    .sm .waveform span {
      width: 2px;
      height: 5px;
    }

    .waveform span:nth-child(2) { animation-delay: 0.12s; }
    .waveform span:nth-child(3) { animation-delay: 0.24s; }
    .waveform span:nth-child(4) { animation-delay: 0.36s; }
    .waveform span:nth-child(5) { animation-delay: 0.48s; }

    @keyframes orb-breathe {
      0%, 100% { transform: scale(1); opacity: 0.55; }
      50% { transform: scale(1.04); opacity: 0.9; }
    }

    @keyframes orb-spin {
      to { transform: rotate(360deg); }
    }

    @keyframes orb-spin-reverse {
      to { transform: rotate(-360deg); }
    }

    @keyframes wave-bar {
      0%, 100% { transform: scaleY(0.45); opacity: 0.7; }
      50% { transform: scaleY(1.35); opacity: 1; }
    }
  `,
})
export class AiOrb {
  readonly state = input<AiVisualState>('idle');
  readonly size = input<'lg' | 'sm'>('lg');
  readonly label = computed(() => STATE_LABELS[this.state()]);
}

