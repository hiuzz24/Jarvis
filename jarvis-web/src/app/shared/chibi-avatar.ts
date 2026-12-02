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
  viewChild,
} from '@angular/core';

import { CHIBI_DEFAULT_SEED, ChibiAnimator } from './chibi/chibi-animator';
import type {
  ChibiAvatarState,
  ChibiEffect,
  ChibiEyeRig,
  ChibiMood,
  ChibiPose,
} from './chibi/chibi-pose';
import {
  CHIBI_DEFAULT_EYE_RIG,
  mapStateToChibiBehavior,
} from './chibi/chibi-pose';

export type { ChibiAvatarState, ChibiEyeBox, ChibiEyeRig } from './chibi/chibi-pose';

export type ChibiRendererMode = 'static-sprite' | 'sprite-sheet' | 'layered' | 'live2d';

export interface ChibiLayeredAssets {
  readonly bodySrc: string;
  readonly headSrc?: string;
  readonly eyesSrc?: string;
  readonly accessoriesSrc?: string;
  readonly overlaySrc?: string;
}

export interface ChibiAssetConfig {
  readonly webpSrc: string;
  readonly pngSrc: string;
  readonly width: number;
  readonly height: number;
  readonly mode: ChibiRendererMode;
  readonly layers?: ChibiLayeredAssets;
  readonly eyes?: ChibiEyeRig;
}

export const NEXA_CHIBI_DEFAULT_ASSET: ChibiAssetConfig = {
  webpSrc: '/assets/chibi/nexa-chibi.webp',
  pngSrc: '/assets/chibi/nexa-chibi-transparent.png',
  width: 1024,
  height: 1024,
  mode: 'static-sprite',
  eyes: CHIBI_DEFAULT_EYE_RIG,
};

export const CHIBI_MAX_FPS = 30;
const CHIBI_FRAME_INTERVAL_MS = 1000 / CHIBI_MAX_FPS;

@Component({
  selector: 'nexa-chibi-avatar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      #stageRef
      class="chibi-stage"
      [attr.data-chibi-state]="state()"
      [attr.data-chibi-mood]="initialBehavior().mood ?? 'Hidden'"
      [attr.data-chibi-effect]="initialBehavior().effect"
      [attr.data-renderer-mode]="asset().mode"
      [attr.data-paused]="isPaused()"
      [style.width.px]="stageWidthPx()"
      [style.height.px]="heightPx()"
      [style.--chibi-size.px]="heightPx()"
      [style.--chibi-eyelid-skin]="eyeRig().eyelidSkinHex"
      [style.--chibi-eyelid-shadow]="eyeRig().eyelidShadowHex"
      [style.--chibi-lash-color]="eyeRig().lashHex"
      aria-hidden="true">
      <div class="chibi-aura"></div>
      <div class="chibi-ground-shadow"></div>
      <div class="chibi-sprite">
        <div class="chibi-art-frame">
          @if (asset().mode === 'layered' && asset().layers; as layers) {
            <img
              class="chibi-img chibi-layer chibi-layer-body"
              [src]="layers.bodySrc"
              alt="NEXA Chibi Companion"
              [attr.width]="asset().width"
              [attr.height]="asset().height"
              decoding="async"
              draggable="false" />
            @if (layers.headSrc) {
              <img
                class="chibi-layer chibi-layer-head"
                [src]="layers.headSrc"
                alt=""
                [attr.width]="asset().width"
                [attr.height]="asset().height"
                decoding="async"
                draggable="false" />
            }
            @if (layers.eyesSrc) {
              <img
                class="chibi-layer chibi-layer-eyes"
                [src]="layers.eyesSrc"
                alt=""
                [attr.width]="asset().width"
                [attr.height]="asset().height"
                decoding="async"
                draggable="false" />
            }
            @if (layers.accessoriesSrc) {
              <img
                class="chibi-layer chibi-layer-accessories"
                [src]="layers.accessoriesSrc"
                alt=""
                [attr.width]="asset().width"
                [attr.height]="asset().height"
                decoding="async"
                draggable="false" />
            }
            @if (layers.overlaySrc) {
              <img
                class="chibi-layer chibi-layer-overlay"
                [src]="layers.overlaySrc"
                alt=""
                [attr.width]="asset().width"
                [attr.height]="asset().height"
                decoding="async"
                draggable="false" />
            }
          } @else {
            <picture class="chibi-picture">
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
          }

          <div class="chibi-eyes-layer">
            <div
              class="chibi-eye chibi-eye-left"
              [style.left.%]="eyeRig().left.x * 100"
              [style.top.%]="eyeRig().left.y * 100"
              [style.width.%]="eyeRig().left.width * 100"
              [style.height.%]="eyeRig().left.height * 100">
              <span class="chibi-eye-gaze"></span>
              <span class="chibi-eyelid"></span>
            </div>
            <div
              class="chibi-eye chibi-eye-right"
              [style.left.%]="eyeRig().right.x * 100"
              [style.top.%]="eyeRig().right.y * 100"
              [style.width.%]="eyeRig().right.width * 100"
              [style.height.%]="eyeRig().right.height * 100">
              <span class="chibi-eye-gaze"></span>
              <span class="chibi-eyelid"></span>
            </div>
          </div>

          <div class="chibi-effects-layer">
            <div class="chibi-fx chibi-fx-dots">
              <span class="fx-dot fx-dot-1"></span>
              <span class="fx-dot fx-dot-2"></span>
              <span class="fx-dot fx-dot-3"></span>
            </div>

            <div class="chibi-fx chibi-fx-sparkles">
              <svg class="fx-star fx-star-1" viewBox="0 0 16 16" fill="currentColor">
                <path d="M8 0L9.9 6.1L16 8L9.9 9.9L8 16L6.1 9.9L0 8L6.1 6.1Z" />
              </svg>
              <svg class="fx-star fx-star-2" viewBox="0 0 16 16" fill="currentColor">
                <path d="M8 1L9.6 6.4L15 8L9.6 9.6L8 15L6.4 9.6L1 8L6.4 6.4Z" />
              </svg>
            </div>

            <div class="chibi-fx chibi-fx-sparks">
              <span class="fx-spark fx-spark-1"></span>
              <span class="fx-spark fx-spark-2"></span>
              <span class="fx-spark fx-spark-3"></span>
            </div>

            <div class="chibi-fx chibi-fx-alert">
              <span class="fx-alert-badge">!</span>
            </div>

            <div class="chibi-fx chibi-fx-sweat">
              <svg class="fx-drop" viewBox="0 0 12 16" fill="currentColor">
                <path d="M6 1C4.1 4.4 1.5 7.4 1.5 10.4A4.5 4.5 0 0 0 10.5 10.4C10.5 7.4 7.9 4.4 6 1Z" />
              </svg>
            </div>

            <div class="chibi-fx chibi-fx-zzz">
              <span class="fx-z fx-z-1">z</span>
              <span class="fx-z fx-z-2">Z</span>
            </div>
          </div>
        </div>
      </div>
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
      pointer-events: none;
      background: transparent;
      border: 0;
      border-radius: 0;
      overflow: visible;
      --chibi-float-y: 0px;
      --chibi-tilt: 0deg;
      --chibi-stretch-y: 1;
      --chibi-squash-x: 1;
      --chibi-blink: 0;
      --chibi-gaze-x: 0;
      --chibi-gaze-y: 0;
      --chibi-glow: 0.14;
      --chibi-effect-phase: 0;
      --chibi-aura-rgb: 217, 138, 108;
    }

    .chibi-stage[data-chibi-mood='Celebrating'],
    .chibi-stage[data-chibi-state='completion'] {
      --chibi-aura-rgb: 52, 211, 153;
    }

    .chibi-stage[data-chibi-mood='Curious'],
    .chibi-stage[data-chibi-state='waiting_approval'],
    .chibi-stage[data-chibi-state='cloud_consent'] {
      --chibi-aura-rgb: 245, 158, 11;
    }

    .chibi-stage[data-chibi-mood='Thinking'],
    .chibi-stage[data-chibi-state='thinking'] {
      --chibi-aura-rgb: 147, 197, 253;
    }

    .chibi-stage[data-chibi-mood='Sad'],
    .chibi-stage[data-chibi-state='error'] {
      --chibi-aura-rgb: 248, 113, 113;
    }

    .chibi-stage[data-chibi-mood='Sleepy'],
    .chibi-stage[data-chibi-state='offline'] {
      --chibi-aura-rgb: 148, 163, 184;
    }

    .chibi-aura {
      position: absolute;
      inset: 12% 2% 4% 2%;
      border-radius: 9999px;
      background: radial-gradient(
        ellipse at 50% 48%,
        rgba(var(--chibi-aura-rgb), calc(var(--chibi-glow, 0.14) * 0.34)),
        transparent 68%
      );
      pointer-events: none;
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
      transform: scaleX(var(--chibi-shadow-scale, 1));
      pointer-events: none;
    }

    .chibi-sprite {
      display: flex;
      align-items: flex-end;
      justify-content: center;
      width: 100%;
      height: 100%;
      transform-origin: 50% 92%;
      transform: translate3d(0, var(--chibi-float-y, 0px), 0)
        rotate(var(--chibi-tilt, 0deg))
        scale(var(--chibi-squash-x, 1), var(--chibi-stretch-y, 1));
      will-change: transform;
      animation: none;
    }

    .chibi-stage[data-paused='true'] .chibi-sprite {
      animation: none !important;
      transition: none !important;
    }

    .chibi-stage[data-chibi-state='offline'] .chibi-img {
      opacity: 0.9;
    }

    .chibi-stage[data-chibi-state='cancelled'] .chibi-img {
      opacity: 0.95;
    }

    .chibi-art-frame {
      position: relative;
      width: var(--chibi-size, 146px);
      height: var(--chibi-size, 146px);
      flex-shrink: 0;
      pointer-events: none;
    }

    .chibi-picture {
      display: block;
      width: 100%;
      height: 100%;
    }

    .chibi-img,
    .chibi-layer {
      display: block;
      width: 100%;
      height: 100%;
      max-width: none;
      object-fit: contain;
      object-position: 50% 100%;
      filter: drop-shadow(0 5px 12px rgba(0, 0, 0, 0.52));
      user-select: none;
      pointer-events: none;
    }

    .chibi-layer {
      position: absolute;
      inset: 0;
    }

    .chibi-layer-head {
      transform-origin: 50% 42%;
      transform: rotate(calc(var(--chibi-tilt, 0deg) * 0.35));
    }

    .chibi-layer-eyes {
      transform: translate3d(
        calc(var(--chibi-gaze-x, 0) * 1.4px),
        calc(var(--chibi-gaze-y, 0) * 1px),
        0
      );
    }

    .chibi-eyes-layer {
      position: absolute;
      inset: 0;
      pointer-events: none;
    }

    .chibi-eye {
      position: absolute;
      overflow: hidden;
      border-radius: 44% 44% 48% 48% / 40% 40% 56% 56%;
    }

    .chibi-eye-gaze {
      position: absolute;
      inset: 14%;
      border-radius: 50%;
      background:
        radial-gradient(circle at 36% 32%, rgba(255, 255, 255, 0.72) 0 18%, transparent 24%),
        radial-gradient(circle at 52% 56%, rgba(58, 24, 22, 0.16) 0 42%, transparent 64%);
      opacity: var(--chibi-gaze-opacity, 0);
      transform: translate3d(
        calc(var(--chibi-gaze-x, 0) * 1.6px),
        calc(var(--chibi-gaze-y, 0) * 1.1px),
        0
      );
    }

    .chibi-eyelid {
      position: absolute;
      top: -6%;
      left: -8%;
      right: -8%;
      height: 112%;
      background: linear-gradient(
        180deg,
        var(--chibi-eyelid-skin, #fee9d3) 0%,
        var(--chibi-eyelid-skin, #fee9d3) 68%,
        var(--chibi-eyelid-shadow, #f3cbb6) 94%
      );
      border-bottom: 1.6px solid var(--chibi-lash-color, #3a1816);
      border-radius: 0 0 48% 48% / 0 0 36% 36%;
      transform: translateY(calc((var(--chibi-blink, 0) - 1) * 102%));
      opacity: var(--chibi-lid-opacity, 0);
    }

    .chibi-effects-layer {
      position: absolute;
      inset: 0;
      pointer-events: none;
    }

    .chibi-fx {
      display: none;
      position: absolute;
      inset: 0;
    }

    .chibi-stage[data-chibi-effect='dots'] .chibi-fx-dots {
      display: block;
    }

    .chibi-stage[data-chibi-effect='sparkles'] .chibi-fx-sparkles {
      display: block;
    }

    .chibi-stage[data-chibi-effect='sparks'] .chibi-fx-sparks {
      display: block;
    }

    .chibi-stage[data-chibi-effect='alert'] .chibi-fx-alert {
      display: block;
    }

    .chibi-stage[data-chibi-effect='sweat'] .chibi-fx-sweat {
      display: block;
    }

    .chibi-stage[data-chibi-effect='zzz'] .chibi-fx-zzz {
      display: block;
    }

    .chibi-fx-dots {
      --p: var(--chibi-effect-phase, 0.5);
    }

    .fx-dot {
      position: absolute;
      width: 4px;
      height: 4px;
      border-radius: 9999px;
      background: var(--nx-info, #7dd3fc);
      box-shadow: 0 0 6px var(--nx-info-subtle, rgba(125, 211, 252, 0.3));
    }

    .fx-dot-1 {
      right: 36px;
      top: 22px;
      opacity: calc(0.4 + 0.6 * var(--chibi-fx-w1, 0.7));
      transform: translateY(calc(var(--chibi-fx-w1, 0.5) * -3px));
    }

    .fx-dot-2 {
      right: 30px;
      top: 19px;
      opacity: calc(0.4 + 0.6 * var(--chibi-fx-w2, 0.5));
      transform: translateY(calc(var(--chibi-fx-w2, 0.5) * -3px));
    }

    .fx-dot-3 {
      right: 24px;
      top: 16px;
      opacity: calc(0.4 + 0.6 * var(--chibi-fx-w3, 0.3));
      transform: translateY(calc(var(--chibi-fx-w3, 0.5) * -3px));
    }

    .fx-star {
      position: absolute;
      color: var(--nx-ok, #34d399);
      filter: drop-shadow(0 0 4px var(--nx-ok-subtle, rgba(52, 211, 153, 0.35)));
    }

    .fx-star-1 {
      width: 11px;
      height: 11px;
      right: 25px;
      top: 14px;
      opacity: calc(0.55 + 0.45 * var(--chibi-fx-w1, 0.7));
      transform: scale(calc(0.75 + 0.32 * var(--chibi-fx-w1, 0.6)))
        rotate(calc(var(--chibi-effect-phase, 0.5) * 90deg));
    }

    .fx-star-2 {
      width: 8px;
      height: 8px;
      left: 29px;
      top: 18px;
      color: var(--nx-accent, #e8d5b5);
      opacity: calc(0.5 + 0.5 * var(--chibi-fx-w2, 0.5));
      transform: scale(calc(0.7 + 0.35 * var(--chibi-fx-w2, 0.5)))
        rotate(calc(var(--chibi-effect-phase, 0.5) * -90deg));
    }

    .fx-spark {
      position: absolute;
      width: 4px;
      height: 4px;
      border-radius: 1px;
      background: var(--nx-accent, #e8d5b5);
      box-shadow: 0 0 5px var(--nx-warn-subtle, rgba(245, 158, 11, 0.4));
    }

    .fx-spark-1 {
      right: 28px;
      top: 32px;
      opacity: calc(0.45 + 0.55 * var(--chibi-fx-w1, 0.6));
      transform: translate(
          calc(var(--chibi-effect-phase, 0.5) * 3px),
          calc(var(--chibi-effect-phase, 0.5) * -5px)
        )
        rotate(45deg);
    }

    .fx-spark-2 {
      left: 31px;
      top: 34px;
      opacity: calc(0.4 + 0.6 * var(--chibi-fx-w2, 0.5));
      transform: translate(
          calc(var(--chibi-effect-phase, 0.5) * -3px),
          calc(var(--chibi-effect-phase, 0.5) * -5px)
        )
        rotate(45deg);
    }

    .fx-spark-3 {
      right: 34px;
      top: 19px;
      width: 3px;
      height: 3px;
      opacity: calc(0.4 + 0.6 * var(--chibi-fx-w3, 0.4));
      transform: translateY(calc(var(--chibi-effect-phase, 0.5) * -4px)) rotate(45deg);
    }

    .fx-alert-badge {
      position: absolute;
      right: 26px;
      top: 14px;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: 15px;
      height: 15px;
      border-radius: 9999px;
      font-size: 10px;
      font-weight: 700;
      line-height: 1;
      color: var(--nx-text-strong, #fef3c7);
      background: var(--nx-warn-subtle, rgba(245, 158, 11, 0.24));
      border: 1px solid var(--nx-warn, #f59e0b);
      transform: translateY(calc(var(--chibi-fx-w1, 0.5) * -3px));
    }

    .fx-drop {
      position: absolute;
      right: 40px;
      top: 38px;
      width: 8px;
      height: 11px;
      color: var(--nx-info, #7dd3fc);
      opacity: calc(0.95 - var(--chibi-effect-phase, 0.5) * 0.45);
      transform: translateY(calc(var(--chibi-effect-phase, 0.5) * 6px));
    }

    .fx-z {
      position: absolute;
      font-weight: 700;
      line-height: 1;
      color: var(--nx-muted, #9ca3af);
    }

    .fx-z-1 {
      right: 34px;
      top: 24px;
      font-size: 9px;
      opacity: calc(0.45 + 0.5 * var(--chibi-fx-w1, 0.6));
      transform: translate(
        calc(var(--chibi-effect-phase, 0.5) * 2px),
        calc(var(--chibi-effect-phase, 0.5) * -5px)
      );
    }

    .fx-z-2 {
      right: 25px;
      top: 14px;
      font-size: 12px;
      opacity: calc(0.4 + 0.55 * var(--chibi-fx-w2, 0.5));
      transform: translate(
        calc(var(--chibi-effect-phase, 0.5) * 3px),
        calc(var(--chibi-effect-phase, 0.5) * -7px)
      );
    }

    @media (forced-colors: active) {
      .chibi-aura,
      .chibi-ground-shadow {
        display: none;
      }

      .fx-alert-badge {
        background: Canvas;
        color: CanvasText;
        border-color: Highlight;
      }
    }
  `,
})
export class NexaChibiAvatarComponent implements OnDestroy {
  private readonly ngZone = inject(NgZone);
  private readonly stageRef = viewChild<ElementRef<HTMLElement>>('stageRef');

  readonly state = input<ChibiAvatarState>('idle');
  readonly reduced = input<boolean>(false);
  readonly paused = input<boolean>(false);
  readonly heightPx = input<number>(146);
  readonly asset = input<ChibiAssetConfig>(NEXA_CHIBI_DEFAULT_ASSET);
  readonly audioLevel = input<number | null>(null);
  readonly seed = input<number>(CHIBI_DEFAULT_SEED);

  readonly stageWidthPx = computed(() => Math.round(this.heightPx() * 0.68));
  readonly eyeRig = computed<ChibiEyeRig>(() => this.asset().eyes ?? CHIBI_DEFAULT_EYE_RIG);
  readonly initialBehavior = computed(() => mapStateToChibiBehavior(this.state(), false));

  private readonly docHidden = signal(
    typeof document !== 'undefined' ? document.hidden : false,
  );

  readonly isPaused = computed(
    () => this.paused() || this.reduced() || this.docHidden() || this.state() === 'hidden',
  );

  private animatorSeed = CHIBI_DEFAULT_SEED;
  private animator = new ChibiAnimator({
    seed: CHIBI_DEFAULT_SEED,
  });
  private rafId: number | null = null;
  private lastFrameMs = 0;
  private latestAudioLevel: number | null = null;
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
    });

    effect(() => {
      const nextSeed = this.seed();
      const nextState = this.state();
      const reduced = this.reduced();
      const paused = this.isPaused();
      const stage = this.stageRef()?.nativeElement;

      if (nextSeed !== this.animatorSeed) {
        this.animatorSeed = nextSeed;
        this.animator = new ChibiAnimator({
          seed: nextSeed,
          initialState: nextState,
        });
      } else {
        this.animator.setState(nextState);
      }

      if (!stage) {
        return;
      }

      if (nextState === 'hidden') {
        this.stopLoop();
        this.applyPoseToStage(stage, this.animator.getLastPose(), 'Hidden');
        return;
      }

      const mood = this.animator.getMood();

      if (reduced) {
        this.stopLoop();
        this.applyPoseToStage(stage, this.animator.staticPose(), mood);
        return;
      }

      if (paused) {
        this.stopLoop();
        this.applyPoseToStage(stage, this.animator.getLastPose(), mood);
        return;
      }

      this.applyPoseToStage(stage, this.animator.getLastPose(), mood);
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
        if (this.destroyed || this.isPaused()) {
          this.rafId = null;
          return;
        }
        if (this.lastFrameMs === 0) {
          this.lastFrameMs = nowMs;
        }
        const elapsedMs = nowMs - this.lastFrameMs;
        if (elapsedMs >= CHIBI_FRAME_INTERVAL_MS - 0.5) {
          const dt = elapsedMs / 1000;
          this.lastFrameMs = nowMs;
          const pose = this.animator.step(dt, {
            audioLevel: this.latestAudioLevel,
            reducedMotion: false,
          });
          const stage = this.stageRef()?.nativeElement;
          if (stage) {
            this.applyPoseToStage(stage, pose, this.animator.getMood());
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

  private applyPoseToStage(
    stage: HTMLElement,
    pose: ChibiPose,
    mood: ChibiMood | 'Hidden',
  ): void {
    const s = stage.style;
    s.setProperty('--chibi-float-y', `${pose.floatY.toFixed(2)}px`);
    s.setProperty('--chibi-tilt', `${pose.tiltDeg.toFixed(2)}deg`);
    s.setProperty('--chibi-stretch-y', pose.stretchY.toFixed(4));
    s.setProperty('--chibi-squash-x', pose.squashX.toFixed(4));
    s.setProperty('--chibi-blink', pose.blink.toFixed(3));
    s.setProperty('--chibi-gaze-x', pose.gazeX.toFixed(3));
    s.setProperty('--chibi-gaze-y', pose.gazeY.toFixed(3));
    s.setProperty('--chibi-glow', pose.glow.toFixed(3));
    s.setProperty(
      '--chibi-shadow-scale',
      Math.max(0.82, Math.min(1.12, 1 + pose.floatY * 0.018)).toFixed(3),
    );
    s.setProperty('--chibi-effect-phase', pose.effectPhase.toFixed(3));
    s.setProperty('--chibi-lid-opacity', Math.min(1, pose.blink * 12).toFixed(3));
    const gazeMag = Math.min(0.75, Math.hypot(pose.gazeX, pose.gazeY) * 0.85 * (1 - pose.blink));
    s.setProperty('--chibi-gaze-opacity', gazeMag.toFixed(3));
    const tau = pose.effectPhase * Math.PI * 2;
    s.setProperty('--chibi-fx-w1', (0.5 + 0.5 * Math.sin(tau)).toFixed(3));
    s.setProperty('--chibi-fx-w2', (0.5 + 0.5 * Math.sin(tau - 1.1)).toFixed(3));
    s.setProperty('--chibi-fx-w3', (0.5 + 0.5 * Math.sin(tau - 2.2)).toFixed(3));

    if (stage.getAttribute('data-chibi-mood') !== mood) {
      stage.setAttribute('data-chibi-mood', mood);
    }
    const effectAttr: ChibiEffect = this.state() === 'hidden' ? 'none' : pose.effect;
    if (stage.getAttribute('data-chibi-effect') !== effectAttr) {
      stage.setAttribute('data-chibi-effect', effectAttr);
    }
  }
}
