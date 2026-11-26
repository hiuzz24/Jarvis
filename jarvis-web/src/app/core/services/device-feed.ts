import { HttpErrorResponse } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';
import { Router } from '@angular/router';

export interface VoiceObservation {device:string;id:string;state:'STARTING'|'ACTIVATED'|'LISTENING'|'PARTIAL'|'FINAL'|'CANCELLED'|'ERROR';transcript:string;at:number;}
import { Device } from '../models/device';
import { ToolRequest } from '../models/tool';
import { AuthService } from './auth-service';

@Injectable({ providedIn: 'root' })
export class DeviceFeed {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly entries = signal<readonly Device[]>([]);
  private readonly live = signal(false);
  private readonly chats = signal(0);
  private readonly speech = signal(0);
  private readonly tools = signal<readonly ToolRequest[]>([]);
  private source?: EventSource;
  private retry?: ReturnType<typeof setTimeout>;
  private silence?: ReturnType<typeof setTimeout>;
  private active = false;
  private generation = 0;

  readonly voiceEvents=signal<VoiceObservation[]>([]);
  readonly devices = this.entries.asReadonly();
  readonly connected = this.live.asReadonly();
  readonly toolHistory = this.tools.asReadonly();
  readonly chatChange = this.chats.asReadonly();
  readonly speechChange = this.speech.asReadonly();

  connect(): void {
    if (this.active) return;
    this.active = true;
    this.open();
  }

  disconnect(): void {
    this.active = false;
    this.generation++;
    this.closeSource();
    clearTimeout(this.retry);
    this.entries.set([]);
    this.tools.set([]);
  }

  private open(): void {
    const source = new EventSource('/api/v1/devices/events');
    this.source = source;
    this.watch(source);
    source.addEventListener('stream.keepalive', () => this.watch(source));
    source.addEventListener('agent.status', (event: MessageEvent<string>) => {
      if (this.source !== source) return;
      try {
        const snapshot: unknown = JSON.parse(event.data);
        if (Array.isArray(snapshot)) {
          this.entries.set(snapshot as Device[]);
          this.live.set(true);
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
    this.live.set(false);
  }

  private reconnect(generation: number): void {
    if (this.active && this.generation === generation) {
      this.retry = setTimeout(() => this.open(), 1500);
    }
  }
}
