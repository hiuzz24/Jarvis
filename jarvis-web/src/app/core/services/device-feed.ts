import { HttpErrorResponse } from '@angular/common/http';
import { inject, Injectable, OnDestroy, signal } from '@angular/core';
import { Router } from '@angular/router';

export interface VoiceObservation {level?:number|null;device:string;id:string;state:'STARTING'|'ACTIVATED'|'LISTENING'|'PARTIAL'|'TRANSCRIBING'|'FINAL'|'CANCELLED'|'ERROR';transcript:string;at:number;}
import { Device } from '../models/device';
import { ToolRequest } from '../models/tool';
import {
  initialReconnectState,
  onReconnectFailure,
  onReconnectReset,
  ReconnectState,
} from '../navigation/reconnect-policy';
import { AuthService } from './auth-service';

@Injectable({ providedIn: 'root' })
export class DeviceFeed implements OnDestroy {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly entries = signal<readonly Device[]>([]);
  private readonly live = signal(false);
  private readonly manualRetry = signal(false);
  private readonly chats = signal(0);
  private readonly speech = signal(0);
  private readonly tools = signal<readonly ToolRequest[]>([]);
  private source?: EventSource;
  private retry?: ReturnType<typeof setTimeout>;
  private silence?: ReturnType<typeof setTimeout>;
  private active = false;
  private generation = 0;
  private reconnectState: ReconnectState = initialReconnectState();
  private wakeListenersAttached = false;

  private readonly onVisibilityChange = () => {
    if (typeof document !== 'undefined' && document.visibilityState === 'visible') {
      this.reconnectIfDisconnected();
    }
  };

  private readonly onOnline = () => {
    this.reconnectIfDisconnected();
  };

  readonly voiceEvents=signal<VoiceObservation[]>([]);
  readonly devices = this.entries.asReadonly();
  readonly connected = this.live.asReadonly();
  readonly showManualRetry = this.manualRetry.asReadonly();
  readonly toolHistory = this.tools.asReadonly();
  readonly chatChange = this.chats.asReadonly();
  readonly speechChange = this.speech.asReadonly();

  connect(): void {
    if (this.active) return;
    this.active = true;
    this.attachWakeListeners();
    this.resetRecoveryState();
    this.open();
  }

  disconnect(): void {
    this.active = false;
    this.generation++;
    this.detachWakeListeners();
    this.resetRecoveryState();
    this.closeSource();
    clearTimeout(this.retry);
    this.retry = undefined;
    this.entries.set([]);
    this.tools.set([]);
  }

  retryConnection(): void {
    clearTimeout(this.retry);
    this.retry = undefined;
    clearTimeout(this.silence);
    this.silence = undefined;
    this.generation++;
    this.resetRecoveryState();
    this.closeSource();
    this.active = true;
    this.attachWakeListeners();
    this.open();
  }

  ngOnDestroy(): void {
    this.detachWakeListeners();
  }

  private resetRecoveryState(): void {
    this.reconnectState = onReconnectReset();
    this.manualRetry.set(false);
  }

  private reconnectIfDisconnected(): void {
    if (!this.active || this.live()) return;
    if (this.source && this.source.readyState === 0 && !this.retry) return;
    this.retryConnection();
  }

  private attachWakeListeners(): void {
    if (this.wakeListenersAttached) return;
    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', this.onVisibilityChange);
    }
    if (typeof window !== 'undefined') {
      window.addEventListener('online', this.onOnline);
    }
    this.wakeListenersAttached = true;
  }

  private detachWakeListeners(): void {
    if (!this.wakeListenersAttached) return;
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', this.onVisibilityChange);
    }
    if (typeof window !== 'undefined') {
      window.removeEventListener('online', this.onOnline);
    }
    this.wakeListenersAttached = false;
  }

  private open(): void {
    clearTimeout(this.retry);
    this.retry = undefined;
    const source = new EventSource('/api/v1/devices/events');
    this.source = source;
    this.watch(source);
    source.addEventListener('stream.keepalive', () => {
      if (this.source !== source) return;
      this.resetRecoveryState();
      this.watch(source);
    });
    source.addEventListener('agent.status', (event: MessageEvent<string>) => {
      if (this.source !== source) return;
      try {
        const snapshot: unknown = JSON.parse(event.data);
        if (Array.isArray(snapshot)) {
          this.entries.set(snapshot as Device[]);
          this.live.set(true);
          this.resetRecoveryState();
          this.watch(source);
        }
      } catch {
        this.interrupted(source);
      }
    });
    source.addEventListener('tool.status', (event: MessageEvent<string>) => {
      if (this.source !== source) return;
      try {
        const snapshot: unknown = JSON.parse(event.data);
        if (Array.isArray(snapshot)) {
          this.tools.set(snapshot as ToolRequest[]);
          this.watch(source);
        }
      } catch {
        this.interrupted(source);
      }
    });
    source.addEventListener('voice.status',(event:MessageEvent<string>)=>{if(this.source!==source)return;try{const data=JSON.parse(event.data);if(Array.isArray(data))this.voiceEvents.set(data);}catch{this.interrupted(source);}});
    source.addEventListener('chat.status', () => {
      if (this.source === source) {
        this.chats.update((value) => value + 1);
        this.watch(source);
      }
    });
    source.onerror = () => this.interrupted(source);
    source.addEventListener('speech.status', () => {
      if (this.source === source) {
        this.speech.update(value => value + 1);
        this.watch(source);
      }
    });
  }

  private watch(source: EventSource): void {
    if (this.source !== source) return;
    clearTimeout(this.silence);
    // The development proxy can leave its downstream socket open after the backend exits.
    this.silence = setTimeout(() => this.interrupted(source), 12_000);
  }

  private interrupted(source: EventSource): void {
    if (this.source !== source) return;
    const generation = this.generation;
    this.closeSource();
    this.auth.me().subscribe({
      next: () => this.reconnect(generation),
      error: (error: unknown) => {
        if (!this.active || this.generation !== generation) return;
        if (error instanceof HttpErrorResponse && error.status === 401) {
          this.disconnect();
          void this.router.navigate(['/login']);
        } else {
          this.reconnect(generation);
        }
      },
    });
  }

  private closeSource(): void {
    this.source?.close();
    this.source = undefined;
    clearTimeout(this.silence);
    this.silence = undefined;
    this.live.set(false);
  }

  private reconnect(generation: number): void {
    if (!this.active || this.generation !== generation) return;
    const decision = onReconnectFailure(this.reconnectState);
    this.reconnectState = decision.nextState;
    this.manualRetry.set(decision.nextState.showManualRetry);
    if (decision.shouldSchedule) {
      this.retry = setTimeout(() => this.open(), decision.delayMs);
    }
  }
}
