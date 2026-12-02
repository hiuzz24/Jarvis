import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  inject,
  input,
  NgZone,
  OnDestroy,
  signal,
  viewChildren,
} from '@angular/core';

import type { TalkWaveformMode } from './talk-waveform-model';
import {
  computeWaveformBars,
  shouldFreezeWaveform,
  smoothWaveformLevel,
  TALK_WAVEFORM_DEFAULT_BARS,
  TALK_WAVEFORM_MAX_DT_S,
  TALK_WAVEFORM_MAX_FPS,
  targetWaveformAmplitude,
} from './talk-waveform-model';

const WAVEFORM_FRAME_INTERVAL_MS = 1000 / TALK_WAVEFORM_MAX_FPS;

@Component({
  selector: 'nexa-talk-waveform',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      class="waveform-track"
      [attr.data-waveform-mode]="mode()"
      [attr.data-frozen]="isFrozen()"
      aria-hidden="true">
      @for (idx of barIndexes(); track idx) {
        <span #barRef class="waveform-bar"></span>
      }
    </div>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }

    .waveform-track {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 4px;
      height: 20px;
      padding: 2px var(--nx-space-2);
      border-radius: var(--nx-radius-sm, 6px);
      background: var(--nx-bg-subtle);
      border: 1px solid var(--nx-border-subtle);
    }

    .waveform-bar {
      flex: 0 0 3px;
      width: 3px;
      height: 100%;
      border-radius: 9999px;
      background: var(--nx-accent);
      opacity: 0.9;
      transform-origin: 50% 50%;
      transform: scaleY(0.18);
      will-change: transform;
    }

    .waveform-track[data-waveform-mode='thinking'] .waveform-bar {
      background: var(--nx-info);
    }

    .waveform-track[data-waveform-mode='idle'] .waveform-bar {
      background: var(--nx-muted);
      opacity: 0.45;
    }

    .waveform-track[data-frozen='true'] .waveform-bar {
      transition: none !important;
      opacity: 0.65;
    }

    @media (forced-colors: active) {
      .waveform-track {
        background: Canvas;
        border-color: ButtonBorder;
      }

      .waveform-bar {
        background: Highlight;
        forced-color-adjust: none;
      }
    }
  `,
})
export class NexaTalkWaveformComponent implements OnDestroy {
  private readonly ngZone = inject(NgZone);
  private readonly barRefs = viewChildren<ElementRef<HTMLElement>>('barRef');

  readonly mode = input<TalkWaveformMode>('idle');
  readonly audioLevel = input<number | null>(null);
  readonly hasSpeech = input<boolean>(false);
  readonly reduced = input<boolean>(false);
  readonly paused = input<boolean>(false);
  readonly bars = input<number>(TALK_WAVEFORM_DEFAULT_BARS);

  readonly barIndexes = computed(() => {
    const count = Math.max(1, Math.min(64, Math.round(this.bars())));
    return Array.from({ length: count }, (_, idx) => idx);
  });

  private readonly docHidden = signal(
    typeof document !== 'undefined' ? document.hidden : false,
  );

  readonly isFrozen = computed(() =>
    shouldFreezeWaveform(this.mode(), this.reduced(), this.paused(), this.docHidden()),
  );

  private rafId: number | null = null;
  private lastFrameMs = 0;
  private elapsedSeconds = 0;
  private smoothedEnergy = 0.05;
  private latestMode: TalkWaveformMode = 'idle';
  private latestAudioLevel: number | null = null;
  private latestHasSpeech = false;
  private destroyed = false;

  private readonly onVisibility = () => {
    const hidden = document.hidden;
    this.docHidden.set(hidden);
    if (hidden) {
      this.stopLoop();
    }
  };

  constructor() {
    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', this.onVisibility);
    }

    effect(() => {
      this.latestAudioLevel = this.audioLevel();
      this.latestHasSpeech = this.hasSpeech();
      this.latestMode = this.mode();
    });

    effect(() => {
      const frozen = this.isFrozen();
      const mode = this.mode();
      const bars = this.barRefs();
      this.latestMode = mode;

      if (bars.length === 0) {
        return;
      }

      if (frozen) {
        this.stopLoop();
        const frozenEnergy =
          mode === 'idle'
            ? 0.05
            : targetWaveformAmplitude(
                mode,
                this.latestAudioLevel,
                0,
                this.latestHasSpeech,
              );
        this.smoothedEnergy = frozenEnergy;
        this.renderBars(bars, computeWaveformBars(frozenEnergy, 0, bars.length, true));
        return;
      }

      const initialEnergy = targetWaveformAmplitude(
        mode,
        this.latestAudioLevel,
        this.elapsedSeconds,
        this.latestHasSpeech,
      );
      this.smoothedEnergy = smoothWaveformLevel(
        this.smoothedEnergy,
        initialEnergy,
        0.033,
      );
      this.renderBars(
        bars,
        computeWaveformBars(this.smoothedEnergy, this.elapsedSeconds, bars.length, false),
      );
      this.startLoop();
    });
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.stopLoop();
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', this.onVisibility);
    }
  }

  private startLoop(): void {
    if (this.rafId !== null || typeof requestAnimationFrame === 'undefined') {
      return;
    }
    this.lastFrameMs = 0;
    this.ngZone.runOutsideAngular(() => {
      const tick = (nowMs: number) => {
        if (this.destroyed || this.isFrozen()) {
          this.rafId = null;
          return;
        }
        if (this.lastFrameMs === 0) {
          this.lastFrameMs = nowMs;
        }
        const elapsedMs = nowMs - this.lastFrameMs;
        if (elapsedMs >= WAVEFORM_FRAME_INTERVAL_MS - 0.5) {
          const dt = Math.min(elapsedMs / 1000, TALK_WAVEFORM_MAX_DT_S);
          this.lastFrameMs = nowMs;
          this.elapsedSeconds += dt;

          const target = targetWaveformAmplitude(
            this.latestMode,
            this.latestAudioLevel,
            this.elapsedSeconds,
            this.latestHasSpeech,
          );
          this.smoothedEnergy = smoothWaveformLevel(this.smoothedEnergy, target, dt);

          const bars = this.barRefs();
          if (bars.length > 0) {
            const heights = computeWaveformBars(
              this.smoothedEnergy,
              this.elapsedSeconds,
              bars.length,
              false,
            );
            this.renderBars(bars, heights);
          }
        }
        this.rafId = requestAnimationFrame(tick);
      };
      this.rafId = requestAnimationFrame(tick);
    });
  }

  private stopLoop(): void {
    if (this.rafId !== null && typeof cancelAnimationFrame !== 'undefined') {
      cancelAnimationFrame(this.rafId);
    }
    this.rafId = null;
    this.lastFrameMs = 0;
  }

  private renderBars(
    bars: readonly ElementRef<HTMLElement>[],
    heights: readonly number[],
  ): void {
    for (let i = 0; i < bars.length; i += 1) {
      const scale = heights[i] ?? 0.12;
      bars[i].nativeElement.style.transform = `scaleY(${scale.toFixed(3)})`;
    }
  }
}
