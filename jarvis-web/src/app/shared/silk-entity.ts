import { DOCUMENT } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  input,
  OnInit,
  signal,
} from '@angular/core';

export type SilkEntityState =
  | 'idle'
  | 'listening'
  | 'thinking'
  | 'executing'
  | 'speaking'
  | 'waiting_approval'
  | 'completion'
  | 'partial'
  | 'offline'
  | 'error';

export type SilkEntitySize = 'xs' | 'sm' | 'md' | 'lg' | 'xl' | 'focus';

let nextSilkId = 0;

@Component({
  selector: 'nexa-silk-entity, jarvis-silk-entity',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <span
      class="silk-root"
      [attr.data-state]="state()"
      [attr.data-size]="normalizedSize()"
      [attr.data-reduced]="reduced()"
      [attr.data-paused]="pageHidden() || reduced()"
      [style.--silk-audio-scale]="audioScale()"
      role="img"
      [attr.aria-label]="ariaText()">
      <span class="silk-halo" aria-hidden="true"></span>

      @if (state() === 'executing') {
        <span class="silk-orbit" aria-hidden="true"></span>
      } @else if (state() === 'waiting_approval') {
        <span class="silk-approval-ring" aria-hidden="true"></span>
      }

      <svg
        class="silk-svg"
        viewBox="4.5 4.5 23 23"
        fill="none"
        xmlns="http://www.w3.org/2000/svg"
        aria-hidden="true">
        <defs>
          <linearGradient [attr.id]="gradA" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" style="stop-color: var(--nx-pearl, #F3EEFA); stop-opacity: 1" />
            <stop offset="48%" style="stop-color: var(--nx-primary, #CABEFF); stop-opacity: 0.96" />
            <stop offset="100%" style="stop-color: var(--nx-cyan, #90D1DF); stop-opacity: 0.92" />
          </linearGradient>
          <linearGradient [attr.id]="gradB" x1="100%" y1="0%" x2="0%" y2="100%">
            <stop offset="0%" style="stop-color: var(--nx-cyan, #90D1DF); stop-opacity: 0.96" />
            <stop offset="55%" style="stop-color: var(--nx-lavender, #A99AF5); stop-opacity: 0.9" />
            <stop offset="100%" style="stop-color: var(--nx-pearl, #E7E0F2); stop-opacity: 0.88" />
          </linearGradient>
        </defs>
        <path
          class="silk-ribbon silk-a"
          d="M7 23C7 16 11 10 18 8C14 13 14 19 19 23C15 25 10 26 7 23Z"
          [attr.fill]="'url(#' + gradA + ')'"
          stroke="rgba(255, 255, 255, 0.22)"
          stroke-width="0.28" />
        <path
          class="silk-ribbon silk-b"
          d="M12 9C15 5 21 6 25 10C21 13 19 17 21 22C17 20 13 17 12 9Z"
          [attr.fill]="'url(#' + gradB + ')'"
          stroke="rgba(255, 255, 255, 0.24)"
          stroke-width="0.28" />
      </svg>
    </span>
  `,
  styles: `
    :host {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      vertical-align: middle;
      flex-shrink: 0;
    }

    .silk-root {
      --silk-dim: 68px;
      --silk-audio-scale: 1;
      position: relative;
      width: var(--silk-dim);
      height: var(--silk-dim);
      display: grid;
      place-items: center;
      user-select: none;
    }

    .silk-root[data-size='xs'] { --silk-dim: 22px; }
    .silk-root[data-size='sm'] { --silk-dim: 28px; }
    .silk-root[data-size='md'] { --silk-dim: 38px; }
    .silk-root[data-size='lg'],
    .silk-root[data-size='focus'] { --silk-dim: 76px; }
    .silk-root[data-size='xl'] { --silk-dim: 92px; }

    .silk-halo {
      position: absolute;
      inset: -22%;
      border-radius: 9999px;
      background: radial-gradient(
        circle at 46% 42%,
        rgba(184, 167, 236, 0.34),
        rgba(144, 209, 223, 0.14) 54%,
        transparent 74%
      );
      filter: blur(12px);
      pointer-events: none;
      transition: opacity 280ms ease, background 280ms ease;
    }

    .silk-root[data-size='xs'] .silk-halo,
    .silk-root[data-size='sm'] .silk-halo {
      inset: -12%;
      filter: blur(5px);
      opacity: 0.85;
    }

    .silk-svg {
      position: relative;
      z-index: 1;
      width: 92%;
      height: 92%;
      transform: scale(var(--silk-audio-scale));
      transition: transform 140ms ease-out, opacity 240ms ease, filter 240ms ease;
      filter: drop-shadow(0 0 14px rgba(184, 167, 236, 0.36));
      will-change: transform, opacity;
    }

    .silk-root[data-state='idle'] .silk-svg {
      animation: silk-breathe 7s ease-in-out infinite;
    }

    .silk-root[data-state='listening'] .silk-halo {
      background: radial-gradient(
        circle at 50% 50%,
        rgba(144, 209, 223, 0.34),
        rgba(169, 154, 245, 0.16) 58%,
        transparent 75%
      );
      animation: silk-halo-pulse 2.2s ease-in-out infinite;
    }

    .silk-root[data-state='listening'] .silk-svg {
      filter: drop-shadow(0 0 16px rgba(144, 209, 223, 0.38));
    }

    .silk-root[data-state='thinking'] .silk-svg {
      animation: silk-think 2.8s ease-in-out infinite;
      filter: drop-shadow(0 0 16px rgba(169, 154, 245, 0.4));
    }

    .silk-root[data-state='executing'] .silk-svg {
      animation: silk-execute 2.2s ease-in-out infinite;
    }

    .silk-root[data-state='speaking'] .silk-halo {
      background: radial-gradient(
        circle at 50% 50%,
        rgba(144, 209, 223, 0.36),
        rgba(231, 224, 242, 0.16) 56%,
        transparent 74%
      );
      animation: silk-halo-pulse 1.5s ease-in-out infinite;
    }

    .silk-root[data-state='speaking'] .silk-svg {
      filter: drop-shadow(0 0 18px rgba(144, 209, 223, 0.42));
    }

    .silk-root[data-state='completion'] .silk-halo {
      background: radial-gradient(
        circle at 50% 50%,
        rgba(52, 211, 153, 0.28),
        rgba(169, 154, 245, 0.12) 58%,
        transparent 75%
      );
    }

    .silk-root[data-state='partial'] .silk-halo,
    .silk-root[data-state='waiting_approval'] .silk-halo {
      background: radial-gradient(
        circle at 50% 50%,
        rgba(251, 191, 36, 0.25),
        rgba(169, 154, 245, 0.1) 58%,
        transparent 75%
      );
    }

    .silk-root[data-state='error'] .silk-halo {
      background: radial-gradient(
        circle at 50% 50%,
        rgba(248, 113, 113, 0.26),
        transparent 70%
      );
    }

    .silk-root[data-state='error'] .silk-svg {
      opacity: 0.82;
      filter: saturate(0.75) drop-shadow(0 0 10px rgba(248, 113, 113, 0.25));
    }

    .silk-root[data-state='offline'] .silk-svg {
      opacity: 0.48;
      filter: grayscale(0.45);
    }

    .silk-root[data-state='offline'] .silk-halo {
      opacity: 0.3;
    }

    .silk-orbit {
      position: absolute;
      inset: 2px;
      border-radius: 9999px;
      border: 1.5px solid transparent;
      border-top-color: var(--nx-cyan);
      border-right-color: rgba(169, 154, 245, 0.45);
      animation: silk-spin 1.4s linear infinite;
      pointer-events: none;
    }

    .silk-approval-ring {
      position: absolute;
      inset: 2px;
      border-radius: 9999px;
      border: 1.5px dashed rgba(251, 191, 36, 0.58);
      pointer-events: none;
    }

    .silk-root[data-paused='true'] *,
    .silk-root[data-reduced='true'] *,
    .silk-root[data-paused='true'] .silk-svg,
    .silk-root[data-reduced='true'] .silk-svg,
    .silk-root[data-paused='true'] .silk-halo,
    .silk-root[data-reduced='true'] .silk-halo {
      animation: none !important;
      transition: none !important;
    }

    @keyframes silk-breathe {
      0%, 100% {
        transform: scale(1) rotate(0deg);
        opacity: 0.9;
      }
      50% {
        transform: scale(1.05) rotate(3deg);
        opacity: 1;
      }
    }

    @keyframes silk-think {
      0%, 100% {
        transform: scale(0.97) rotate(-2deg);
        opacity: 0.92;
      }
      50% {
        transform: scale(1.06) rotate(4deg);
        opacity: 1;
      }
    }

    @keyframes silk-execute {
      0%, 100% {
        transform: scale(0.99);
      }
      50% {
        transform: scale(1.04);
      }
    }

    @keyframes silk-halo-pulse {
      0%, 100% {
        opacity: 0.72;
        transform: scale(0.97);
      }
      50% {
        opacity: 1;
        transform: scale(1.07);
      }
    }

    @keyframes silk-spin {
      to {
        transform: rotate(360deg);
      }
    }
  `,
})
export class NexaSilkEntityComponent implements OnInit {
  private readonly doc = inject(DOCUMENT);
  private readonly destroyRef = inject(DestroyRef);
  private readonly uid = ++nextSilkId;

  readonly gradA = `nexa_silk_a_${this.uid}`;
  readonly gradB = `nexa_silk_b_${this.uid}`;

  readonly state = input<SilkEntityState>('idle');
  readonly size = input<SilkEntitySize>('lg');
  readonly reduced = input(false);
  /**
   * Real audio RMS/peak level [0..1] ONLY when an active real microphone stream
   * or live speech playback analyzer is attached. Must remain null otherwise.
   */
  readonly audioLevel = input<number | null>(null);

  readonly pageHidden = signal(typeof document !== 'undefined' ? document.hidden : false);

  readonly normalizedSize = computed(() => (this.size() === 'focus' ? 'lg' : this.size()));

  readonly audioScale = computed(() => {
    const level = this.audioLevel();
    const s = this.state();
    if (this.reduced() || this.pageHidden() || level === null || !Number.isFinite(level)) {
      return '1';
    }
    if (s !== 'listening' && s !== 'speaking') {
      return '1';
    }
    const clamped = Math.max(0, Math.min(1, level));
    return (1 + clamped * 0.16).toFixed(3);
  });

  readonly ariaText = computed(() => {
    switch (this.state()) {
      case 'listening':
        return 'NEXA đang nghe';
      case 'thinking':
        return 'NEXA đang suy nghĩ';
      case 'executing':
        return 'NEXA đang thực thi tác vụ';
      case 'speaking':
        return 'NEXA đang trả lời bằng giọng nói';
      case 'waiting_approval':
        return 'NEXA đang chờ xác nhận từ chủ nhân';
      case 'completion':
        return 'NEXA đã hoàn tất tác vụ';
      case 'partial':
        return 'NEXA hoàn tất một phần tác vụ';
      case 'offline':
        return 'NEXA đang ngoại tuyến';
      case 'error':
        return 'NEXA gặp sự cố';
      default:
        return 'NEXA sẵn sàng';
    }
  });

  ngOnInit(): void {
    const targetDoc = this.doc;
    if (!targetDoc || typeof targetDoc.addEventListener !== 'function') return;
    const onVisibility = () => this.pageHidden.set(Boolean(targetDoc.hidden));
    targetDoc.addEventListener('visibilitychange', onVisibility, { passive: true });
    this.destroyRef.onDestroy(() => {
      targetDoc.removeEventListener('visibilitychange', onVisibility);
    });
  }
}
