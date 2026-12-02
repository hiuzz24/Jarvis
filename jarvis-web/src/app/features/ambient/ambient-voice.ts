import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';

import { NexaTalkWaveformComponent } from '../../shared/talk-waveform';
import type { TalkWaveformMode } from '../../shared/talk-waveform-model';
import type { AmbientSurfaceState } from './ambient-model';

@Component({
  selector: 'nexa-ambient-voice',
  imports: [NexaTalkWaveformComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (state()) {
      @case ('listening') {
        <p class="surface-copy line-clamp-2" data-ambient-drag-zone>
          @if (liveTranscript()) {
            “{{ liveTranscript() }}”
          } @else if (micNotice()) {
            {{ micNotice() }}
          } @else {
            {{ voiceNotice() || 'Đang nhận dạng giọng nói…' }}
          }
        </p>
        <nexa-talk-waveform
          [mode]="waveformMode()"
          [audioLevel]="audioLevel()"
          [hasSpeech]="hasSpeech()"
          [reduced]="reduced()"
          [paused]="paused()" />
      }

      @case ('speaking') {
        <p class="surface-copy line-clamp-2" data-ambient-drag-zone>{{ spokenPreview() }}</p>
        <nexa-talk-waveform
          [mode]="waveformMode()"
          [audioLevel]="audioLevel()"
          [hasSpeech]="true"
          [reduced]="reduced()"
          [paused]="paused()" />
      }

      @case ('cancelled') {
        <p class="surface-copy line-clamp-1" data-ambient-drag-zone>Đã hủy phiên ghi âm giọng nói.</p>
        <div class="surface-actions" data-no-ambient-drag (mousedown)="$event.stopPropagation()">
          <button type="button" class="pill-mini-btn" (click)="retryListening.emit()">
            Nói lại
          </button>
        </div>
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
      line-height: 1.34;
      font-weight: 500;
      color: var(--nx-text-strong);
      overflow-wrap: anywhere;
    }

    .surface-actions {
      display: flex;
      justify-content: flex-end;
      align-items: center;
      gap: var(--nx-space-2);
      padding-top: 2px;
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

    .pill-mini-btn:focus-visible {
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
      .pill-mini-btn {
        background: ButtonFace;
        color: ButtonText;
        border-color: ButtonBorder;
      }
    }
  `,
})
export class AmbientVoiceComponent {
  readonly state = input.required<AmbientSurfaceState>();
  readonly liveTranscript = input<string>('');
  readonly micNotice = input<string>('');
  readonly voiceNotice = input<string>('');
  readonly spokenPreview = input<string>('Đang phát phản hồi bằng giọng nói...');
  readonly audioLevel = input<number | null>(null);
  readonly reduced = input<boolean>(false);
  readonly paused = input<boolean>(false);

  readonly retryListening = output<void>();

  readonly hasSpeech = computed(
    () =>
      this.liveTranscript().trim().length > 0 ||
      (this.audioLevel() !== null && (this.audioLevel() ?? 0) > 0.08),
  );

  readonly waveformMode = computed<TalkWaveformMode>(() =>
    this.state() === 'speaking' ? 'speaking' : 'listening',
  );
}
