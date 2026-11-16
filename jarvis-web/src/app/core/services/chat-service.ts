import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { timeout } from 'rxjs';

import { ToolRequest } from '../models/tool';
import { AuthService } from './auth-service';

export type Provider = 'mock' | 'qwen';
export type ChatModel = 'mock-fixed' | 'qwen-plus-character' | 'qwen-flash-character';

export interface ProviderStatus {
  id: Provider;
  model: ChatModel;
  lastCheck: { at: string; httpStatus: number | null; latencyMs: number; errorCode: string | null } | null;
  available: boolean;
  reason: string | null;
}

export interface Conversation {
  id: string;
  title: string;
  updatedAt: string;
}

export interface Turn {
  id: string;
  provider: Provider;
  model: string;
  status: 'QUEUED' | 'RUNNING' | 'WAITING_TOOL' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
  errorCode: string | null;
  input: string;
  reply: string | null;
  toolResult: string | null;
  inputTokens: number | null;
  outputTokens: number | null;
  tool: ToolRequest | null;
}

export interface SendMessage {
  content: string;
  provider: Provider;
  model: ChatModel;
  deviceId: string | null;
  cloudConsent: boolean;
}

@Injectable({ providedIn: 'root' })
export class ChatService {
  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);

  providers() {
    return this.http.get<{ defaultProvider: Provider; defaultModel: ChatModel; providers: ProviderStatus[] }>('/api/v1/ai/providers/status')
      .pipe(timeout(5000));
  }

  conversations() {
    return this.http.get<Conversation[]>('/api/v1/conversations').pipe(timeout(5000));
  }

  create(title: string) {
    return this.auth.mutate<Conversation>('POST', '/api/v1/conversations', { title });
  }

  delete(id: string) {
    return this.auth.mutate<void>('DELETE', this.path(id));
  }

  messages(id: string) {
    return this.http.get<Turn[]>(this.path(id) + '/messages').pipe(timeout(5000));
  }

  send(id: string, message: SendMessage, key: string) {
    return this.auth.mutate<Turn>('POST', this.path(id) + '/messages', message, { 'Idempotency-Key': key });
  }

  cancel(id: string) {
    return this.auth.mutate<Turn>('POST', '/api/v1/ai/turns/' + encodeURIComponent(id) + '/cancel');
  }

  private path(id: string): string {
    return '/api/v1/conversations/' + encodeURIComponent(id);
  }
}
