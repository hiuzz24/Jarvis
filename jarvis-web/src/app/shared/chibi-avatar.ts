import { ChangeDetectionStrategy, Component, computed, input, OnDestroy, signal } from '@angular/core';

export type ChibiRendererMode = 'static-sprite' | 'sprite-sheet' | 'layered' | 'live2d';

export type ChibiAvatarState =
  | 'hidden'
  | 'offline'
  | 'awakening'
  | 'idle'
  | 'listening'
  | 'thinking'
  | 'executing'
  | 'waiting_approval'
  | 'cloud_consent'
  | 'speaking'
  | 'completion'
  | 'partial'
  | 'error'
  | 'cancelled';

export interface ChibiAssetConfig {
  readonly webpSrc: string;
  readonly pngSrc: string;
  readonly width: number;
  readonly height: number;
  readonly mode: ChibiRendererMode;
}

export const NEXA_CHIBI_DEFAULT_ASSET: ChibiAssetConfig = {
  webpSrc: '/assets/chibi/nexa-chibi.webp',
  pngSrc: '/assets/chibi/nexa-chibi-transparent.png',
  width: 1024,
  height: 1024,
  mode: 'static-sprite',
};

@Component({
  selector: 'nexa-chibi-avatar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      class="chibi-stage"
      [attr.data-chibi-state]="state()"
      [attr.data-renderer-mode]="asset().mode"
      [attr.data-paused]="isPaused()"
      [style.width.px]="stageWidthPx()"
      [style.height.px]="heightPx()"
      [style.--chibi-size.px]="heightPx()"
      aria-hidden="true">
      <div class="chibi-ground-shadow"></div>
      <picture class="chibi-sprite">
        <source [attr.srcset]="asset().webpSrc" type="image/webp" />
        <img
          class="chibi-img"
          [src]="asset().pngSrc"
          alt="NEXA Chibi Companion"
          [attr.width]="asset().width"
          [attr.height]="asset().height"
          decoding="async"
          draggable="false" />
      </picture>
    </div>
  `,
  styles: `
    :host {
      display: inline-block;
      background: transparent;
      border: 0;
      border-radius: 0;
      padding: 0;
      flex-shrink: 0;
      overflow: visible;
      user-select: none;
    }

    .chibi-stage {
      position: relative;
      display: flex;
      align-items: flex-end;
      justify-content: center;
      background: transparent;
      border: 0;
      border-radius: 0;
      overflow: visible;
    }

    .chibi-ground-shadow {
      position: absolute;
      bottom: 3px;
      left: 4%;
      right: 0;
      margin: 0 auto;
      width: 62%;
      height: 7px;
      border-radius: 9999px;
      background: radial-gradient(ellipse at center, rgba(0, 0, 0, 0.56), transparent 72%);
      pointer-events: none;
    }

    .chibi-sprite {
      display: flex;
      align-items: flex-end;
      justify-content: center;
      width: 100%;
      height: 100%;
      transform-origin: 50% 92%;
      will-change: transform;
    }

    .chibi-img {
      display: block;
      width: var(--chibi-size, 146px);
      height: var(--chibi-size, 146px);
      max-width: none;
      flex-shrink: 0;
      object-fit: contain;
      object-position: 50% 100%;
      filter: drop-shadow(0 5px 12px rgba(0, 0, 0, 0.52));
      user-select: none;
      pointer-events: none;
    }

    /* State-driven lightweight sprite motion (single canonical artwork; no warping or fake lip-sync) */
    .chibi-stage[data-paused="false"][data-chibi-state="idle"] .chibi-sprite {
      animation: chibi-breathe 3.6s ease-in-out infinite;
    }

    .chibi-stage[data-paused="false"][data-chibi-state="awakening"] .chibi-sprite {
      animation: chibi-awaken 380ms cubic-bezier(0.22, 1, 0.36, 1) 1;
    }

    .chibi-stage[data-paused="false"][data-chibi-state="listening"] .chibi-sprite {
      animation: chibi-listen 1.9s ease-in-out infinite;
    }

    .chibi-stage[data-paused="false"][data-chibi-state="thinking"] .chibi-sprite {
      animation: chibi-think 2.6s ease-in-out infinite;
    }

    .chibi-stage[data-paused="false"][data-chibi-state="executing"] .chibi-sprite {
      animation: chibi-exec 2.2s ease-in-out infinite;
    }

    .chibi-stage[data-paused="false"][data-chibi-state="speaking"] .chibi-sprite {
      animation: chibi-speak 1.15s ease-in-out infinite;
    }

    .chibi-stage[data-paused="false"][data-chibi-state="completion"] .chibi-sprite,
    .chibi-stage[data-paused="false"][data-chibi-state="partial"] .chibi-sprite {
      animation: chibi-celebrate 520ms cubic-bezier(0.22, 1, 0.36, 1) 1;
    }

    .chibi-stage[data-paused="false"][data-chibi-state="waiting_approval"] .chibi-sprite,
    .chibi-stage[data-paused="false"][data-chibi-state="cloud_consent"] .chibi-sprite {
      animation: chibi-attentive 2.8s ease-in-out infinite;
    }

    .chibi-stage[data-paused="false"][data-chibi-state="error"] .chibi-sprite {
      animation: chibi-error-settle 360ms ease-out 1;
    }

    .chibi-stage[data-chibi-state="offline"] .chibi-img {
      opacity: 0.9;
    }

    .chibi-stage[data-chibi-state="cancelled"] .chibi-img {
      opacity: 0.95;
    }

    .chibi-stage[data-paused="true"] .chibi-sprite {
      animation: none !important;
      transition: none !important;
      transform: none !important;
    }

    @keyframes chibi-breathe {
      0%, 100% { transform: translateY(0) scale(1); }
      50% { transform: translateY(-2px) scale(1.008, 1.016); }
    }

    @keyframes chibi-awaken {
      0% { transform: translateY(6px) scale(0.95); opacity: 0.25; }
      100% { transform: translateY(0) scale(1); opacity: 1; }
    }

    @keyframes chibi-listen {
      0%, 100% { transform: translateY(-1px) rotate(0deg) scale(1.01); }
      50% { transform: translateY(-3px) rotate(-1.3deg) scale(1.016); }
    }

    @keyframes chibi-think {
      0%, 100% { transform: translateY(0) rotate(0.4deg); }
      50% { transform: translateY(-1.5px) rotate(1.3deg); }
    }

    @keyframes chibi-exec {
      0%, 100% { transform: translateY(0) scale(1.005); }
      50% { transform: translateY(-2px) scale(1.012); }
    }

    @keyframes chibi-speak {
      0%, 100% { transform: translateY(0) scale(1); }
      50% { transform: translateY(-2.5px) scale(1.012); }
    }

    @keyframes chibi-celebrate {
      0% { transform: translateY(0) scale(1); }
      45% { transform: translateY(-4px) scale(1.018); }
      100% { transform: translateY(0) scale(1); }
    }

    @keyframes chibi-attentive {
      0%, 100% { transform: translateY(0) scale(1.005); }
      50% { transform: translateY(-1.5px) rotate(-0.8deg) scale(1.01); }
    }

    @keyframes chibi-error-settle {
      0% { transform: translateX(-2px); }
      40% { transform: translateX(2px); }
      100% { transform: translateX(0); }
    }
  `,
})
export class NexaChibiAvatarComponent implements OnDestroy {
  readonly state = input<ChibiAvatarState>('idle');
  readonly reduced = input<boolean>(false);
  readonly paused = input<boolean>(false);
  readonly heightPx = input<number>(146);
  readonly asset = input<ChibiAssetConfig>(NEXA_CHIBI_DEFAULT_ASSET);
  readonly stageWidthPx = computed(() => Math.round(this.heightPx() * 0.68));

  private readonly docHidden = signal(
    typeof document !== 'undefined' ? document.hidden : false,
  );

  readonly isPaused = computed(
    () => this.paused() || this.reduced() || this.docHidden() || this.state() === 'hidden',
  );

  private readonly onVisibility = () => {
    this.docHidden.set(document.hidden);
  };

  constructor() {
    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', this.onVisibility);
    }
  }

  ngOnDestroy(): void {
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', this.onVisibility);
    }
  }
}
