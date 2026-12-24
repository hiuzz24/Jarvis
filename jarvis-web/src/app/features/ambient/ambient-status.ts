import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize } from 'rxjs';
import { SpeechService } from '../../core/services/speech-service';
import { OrbDeck } from './ambient';
import { formatAmbientErrorMessage, formatAmbientPartialMessage, sanitizeAmbientText } from './ambient-model';
import { AmbientVoiceComponent } from './ambient-voice';

@Component({
  selector: 'nexa-ambient-status',
  imports: [AmbientVoiceComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section aria-live="polite" [attr.data-phase]="deck.phase()" [class.badge]="badge()" [class.session]="compactVoice()" [class.caption]="!deck.open() && !deck.hasDecision() && !deck.privateTask() && !badge() && !compactVoice()">
      @if (compactVoice()) {
        <div class="session-line">
          <span>{{ state.listeningActive() ? 'Đang nghe' : 'Đang nói' }}</span>
          <button type="button" class="session-stop" [disabled]="stopping()"
            [attr.aria-label]="state.listeningActive() ? 'Dừng nghe' : 'Dừng đọc'"
            [title]="state.listeningActive() ? 'Dừng nghe' : 'Dừng đọc'"
            (click)="state.listeningActive() ? voice.cancel() : stopSpeech(false)">
            <span aria-hidden="true"></span>
          </button>
        </div>
        @if (sessionText()) { <p class="session-copy">{{ sessionText() }}</p> }
      } @else if (badge()) {
        <div class="badge-line">
          <i aria-hidden="true"></i>
          <button type="button" class="badge-text" (click)="openChat.emit()" [title]="badgeText()">
            {{ badgeText() }}
          </button>
          @if (deck.inProgress()) {
            <button type="button" class="stop" (click)="voice.progress() ? voice.cancel() : cancelTurn.emit()"
              [disabled]="cancelling() || (!canStop() && !voice.progress())"
              title="Dừng xử lý (Esc hai lần)" aria-keyshortcuts="Escape Escape">
              {{ cancelling() ? 'Đang dừng…' : 'Dừng · Esc×2' }}
            </button>
          } @else {
            <button type="button" class="view" title="Mở hội thoại" aria-label="Mở hội thoại" (click)="openChat.emit()">↗</button>
          }
        </div>
        @if (deck.autoHide()) { <div class="countdown" aria-hidden="true"></div> }
      } @else if (deck.privateTask()) {
        <strong>{{ deck.taskState() === 'PRIVATE' ? 'Thao tác riêng tư' : 'Cần bạn phản hồi' }}</strong>
        <p>{{ handoff() }}</p>
      } @else if (voice.pending()) {
        <p>{{ voice.notice() }}</p>
      } @else if (voice.preview() && !deck.open()) {
        <p>Đã nhận tên quy trình. Mở hội thoại để kiểm tra bản nháp.</p>
      } @else if (state.listeningActive() || deck.speaking()) {
        <nexa-ambient-voice [state]="state.listeningActive() ? 'listening' : 'speaking'"
          [liveTranscript]="transcript()" [voiceNotice]="voice.notice()" [spokenPreview]="result()"
          [paused]="!state.nativeVisible()" [reduced]="state.reducedMotion() || state.systemReducedMotion()"
          [audioLevel]="state.audioLevel()" />
      } @else if (deck.inProgress()) {
        <div class="progress"><i></i><span>{{ progress() }}</span></div>
        @if (steps(); as step) { <progress [value]="step.done" [max]="step.total" [attr.aria-label]="'Đã xong ' + step.done + '/' + step.total"></progress> }
      } @else if (deck.transient() === 'failure') {
        <strong>Không thể hoàn tất</strong>
        <p>{{ failure() }}</p>
        @if (deck.open() && state.latestTurn()?.errorCode; as code) {
          <details><summary>Chi tiết kỹ thuật</summary><code>{{ code }}</code></details>
        }
      } @else if (deck.transient() === 'cancelled') {
        <strong>Đã dừng</strong>
      } @else {
        <p>{{ result() }}</p>
      }
      @if (!deck.open() && deck.transient() && !deck.hasDecision() && !deck.privateTask()) {
        <button type="button" class="close-comment" aria-label="Ẩn chú thích" title="Ẩn chú thích" (click)="deck.showOrb()">×</button>
      }
      @if (speechError()) { <p role="alert">{{speechError()}}</p> }
      <div class="actions" [hidden]="badge() || compactVoice() || (!deck.open() && !deck.hasDecision() && !deck.privateTask())">
        @if (!deck.open() && !voice.pending()) {
          <button type="button" (click)="openChat.emit()">Mở hội thoại</button>
        }
        @if (state.listeningActive() && voice.groqAsr()) {
          <button type="button" (click)="voice.toggleDialogue()">{{ voice.continuous() ? 'Kết thúc đối thoại' : 'Đối thoại' }}</button>
        }
        @if (state.listeningActive() || voice.progress()) {
          <button type="button" class="stop" (click)="voice.cancel()">Dừng</button>
        } @else if (deck.speaking()) {
          <button type="button" [disabled]="stopping()" (click)="stopSpeech(true)">Nói tiếp</button>
          <button type="button" class="stop" [disabled]="stopping()" (click)="stopSpeech(false)">Dừng</button>
        } @else if (canStop() && !deck.open()) {
          <button type="button" class="stop" [disabled]="cancelling()" (click)="cancelTurn.emit()">{{ cancelling() ? 'Đang dừng…' : 'Dừng' }}</button>
        } @else if (deck.transient()) {
          <button type="button" (click)="deck.showOrb()">Xong</button>
        }
      </div>
    </section>
  `,
  styles: `
    :host { display:block; }
    section.session { padding:0; gap:10px; background:transparent; }
    .session-line { display:flex; align-items:center; gap:7px; width:fit-content; max-width:100%;
      margin-inline:auto; padding:3px 4px 3px 10px; border-radius:999px;
      background:var(--nx-float-badge); color:var(--nx-float-tray-ink);
      font-size:11px; line-height:20px; box-shadow:0 2px 10px var(--nx-float-shadow); }
    .session-line .session-stop { display:grid; place-items:center; flex:none; width:20px; height:20px;
      min-width:20px; padding:0; border-radius:50%; background:var(--nx-float-stop); }
    .session-stop span { width:7px; height:7px; border-radius:1px; background:white; }
    .session-copy { width:fit-content; max-width:min(320px,100%); box-sizing:border-box; margin-inline:auto;
      padding:12px 18px; border-radius:24px; background:var(--nx-float-paper); color:var(--nx-float-ink);
      font-size:20px; line-height:28px; font-weight:400; overflow-wrap:anywhere; }
    section.caption { position:relative; padding:12px 18px; font-size:20px; line-height:28px; font-weight:400; text-align:center; }
    .close-comment { position:absolute; left:4px; top:4px; width:20px; height:20px; padding:0; display:grid; place-items:center; opacity:0; font:400 16px/1 var(--nx-font-sans); }
    section:hover .close-comment,.close-comment:focus-visible { opacity:1; }
    section.caption strong { font:500 13px/20px var(--nx-font-sans); color:var(--nx-muted); }
    .session button:focus-visible { outline:2px solid currentColor; outline-offset:2px; }
    @media(forced-colors:active) {
      .session-line,.session-copy { background:Canvas; color:CanvasText; border:1px solid CanvasText; box-shadow:none; }
      .session-line .session-stop { background:ButtonFace; border:1px solid ButtonText; }
      .session-stop span { background:ButtonText; }
    }

    section { display:grid; gap:7px; padding:13px 15px; color:var(--nx-text); font-size:13px; line-height:1.5; overflow-wrap:anywhere; }
    p { margin:0; }
    .actions, .progress { display:flex; align-items:center; gap:8px; flex-wrap:wrap; }
    .progress span { flex:1; }
    i { width:8px; height:8px; border-radius:50%; background:var(--nx-violet); }
    [data-phase='executing'] i { background:var(--nx-ambient-mint); }
    progress { width:100%; height:4px; accent-color:var(--nx-ambient-mint); }
    .actions { justify-content:flex-end; }
    button { border:0; border-radius:24px; background:var(--orb-hover); padding:6px 11px; color:var(--nx-text); cursor:pointer; font:500 12px/1.5 var(--nx-font-sans); }
    button:hover { background:var(--nx-control-hover); }
    .stop { color:var(--nx-danger); background:var(--nx-danger-subtle); min-width:64px; }
    summary { cursor:pointer; color:var(--nx-muted); font-size:12px; }
    .actions:empty, .actions[hidden] { display:none; }
    section:has(.badge-line) { padding:8px 12px; gap:3px; }
    .badge-line { display:flex; align-items:center; gap:9px; min-width:0; }
    .badge-line i { background:var(--orb-dot); flex:none; }
    .badge-line button { flex:none; white-space:nowrap; }
    .badge-line .badge-text {
      flex:1; min-width:0; overflow:hidden; text-overflow:ellipsis;
      display:-webkit-box; -webkit-line-clamp:1; -webkit-box-orient:vertical;
      white-space:normal; overflow-wrap:normal; word-break:normal; line-height:28px;
      text-align:left; padding:0; background:none; border-radius:4px;
    }
    .badge-text:hover { text-decoration:underline; }
    .view { font-size:16px; line-height:1; padding:6px 8px; }
    .countdown { height:2px; border-radius:2px; background:var(--orb-c2);
      transform-origin:left; animation:countdown 5s linear forwards; }
    @keyframes countdown { to { transform:scaleX(0); } }
    section.badge { display:block; width:fit-content; max-width:100%; box-sizing:border-box; margin:0 auto; padding:3px 4px 3px 10px; border-radius:999px; background:var(--nx-float-badge); color:var(--nx-float-tray-ink); box-shadow:0 2px 10px var(--nx-float-shadow); }
    section.badge .badge-line { gap:6px; }
    section.badge .badge-line i { display:none; }
    section.badge .badge-text { display:block; max-width:220px; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; line-height:20px; font-size:11px; color:inherit; }
    section.badge .stop { position:relative; min-width:20px; width:20px; height:20px; padding:0; border-radius:50%; background:var(--nx-float-stop); font-size:0; }
    section.badge .stop::after { content:''; position:absolute; width:7px; height:7px; left:6.5px; top:6.5px; border-radius:1px; background:white; }
    @media (forced-colors:active) { section.badge { background:Canvas; color:CanvasText; border:1px solid CanvasText; box-shadow:none; } section.badge .stop { background:ButtonFace; border:1px solid ButtonText; } section.badge .stop::after { background:ButtonText; } }
    section.badge { pointer-events:auto; }
    section.badge button:focus-visible { outline:2px solid currentColor; outline-offset:2px; }
  `,
})
export class AmbientStatusComponent {
  readonly deck = inject(OrbDeck);
  readonly state = this.deck.state;
  readonly voice = this.deck.voice;
  private readonly destroy = inject(DestroyRef);
  private readonly speech = inject(SpeechService);
  readonly canStop = input(false);
  readonly cancelling = input(false);
  readonly cancelTurn = output<void>();
  readonly openChat = output<void>();
  readonly stopping = signal(false);
  readonly compactVoice = computed(() => !this.deck.open() && !this.deck.hasDecision()
    && !this.deck.privateTask() && (this.state.listeningActive() || this.deck.speaking()));
  readonly sessionText = computed(() => this.state.listeningActive()
    ? this.transcript() : this.result());
  readonly speechError = signal('');
  private readonly restart = signal<{until:number; scope:unknown} | null>(null);
  readonly transcript = computed(() => sanitizeAmbientText(this.state.liveTranscript(), '', 160));
  readonly handoff = computed(() => {
    const turn = this.state.latestTurn();
    if (this.deck.taskState() === 'PRIVATE') return 'Bạn hãy tự hoàn tất bước này trên thiết bị.';
    if (turn?.status === 'WAITING_TOOL' && turn.errorCode === 'WAITING_USER') {
      return sanitizeAmbientText(turn.reply || turn.toolResult, 'Mở hội thoại để xem yêu cầu và tiếp tục.', 200);
    }
    return 'Mở hội thoại để xem yêu cầu và tiếp tục.';
  });
  readonly progress = computed(() => this.voice.progress() || (this.deck.phase() === 'executing'
    ? sanitizeAmbientText(this.state.aiStateInfo().label, 'Đang thực thi…', 120) : 'Đang xử lý yêu cầu…'));
  readonly badge = this.deck.badge;
  readonly badgeText = computed(() => {
    if (this.deck.transient() === 'cancelled') return 'Đã dừng';
    if (this.deck.phase() === 'done') return this.state.latestTurnIsPartial()
      ? 'Hoàn tất một phần · ' + this.result() : 'Hoàn tất · ' + this.result();
    const step = this.steps();
    return this.progress() + (step ? ' · ' + step.done + '/' + step.total : '');
  });
  readonly steps = computed(() => {
    const steps = this.state.latestTask()?.steps;
    return steps?.length ? { done: steps.filter(step => step.state === 'SUCCEEDED').length, total: steps.length } : null;
  });
  readonly failure = computed(() => formatAmbientErrorMessage(this.state.lastChatErrorMessage()));
  readonly result = computed(() => {
    const turn = this.state.latestTurn();
    if (this.state.latestTurnIsPartial()) return formatAmbientPartialMessage(turn?.toolResult, turn?.reply, turn?.errorCode);
    return sanitizeAmbientText(turn?.reply || turn?.toolResult, 'Đã hoàn tất yêu cầu.', 220);
  });

  constructor() {
    effect(() => {
      const req = this.restart();
      if (!req || this.state.activeSpeechJob()) return;
      this.restart.set(null);
      if (req.until >= Date.now() && req.scope && req.scope === this.voice.workflows.scope() &&
          this.state.nativeVisible() && !document.hidden) this.deck.startVoice();
    });
  }

  stopSpeech(restart: boolean): void {
    const device = this.state.selectedDeviceId(), scope = this.voice.workflows.scope();
    if (!device || this.stopping()) return;
    this.voice.endDialogue();
    this.speechError.set('');
    this.stopping.set(true);
    const until = Date.now() + 5000;
    this.speech.stop(device).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.stopping.set(false))).subscribe({
      next: () => { if (restart) this.restart.set({scope, until}); },
      error: () => this.speechError.set('Không xác minh được việc dừng giọng nói.'),
    });
  }
}

