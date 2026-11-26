import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { timeout } from 'rxjs';

import { ToolRequest } from '../models/tool';
import { AuthService } from './auth-service';

export type Provider = 'mock' | 'qwen' | 'gemini';
export const GEMINI_MODELS = [
  'gemini-4-hydrogen',
  'gemini-3.8-flash',
  'gemini-3.6-flash',
  'gemini-3.5-flash-lite',
  'gemini-3.1-flash-lite',
] as const;

export type ChatModel =
  | 'mock-fixed'
  | 'qwen-plus-character'
  | 'qwen-flash-character'
  | 'qwen-plus'
  | (typeof GEMINI_MODELS)[number];

export function providerForModel(model: string): Provider {
  return model === 'mock-fixed' ? 'mock' : model.startsWith('gemini-') ? 'gemini' : 'qwen';
}

export function modelDisplayName(model: string | null | undefined): string {
  if (!model) return 'Mặc định';
  const labels: Record<string, string> = {
    'gemini-4-hydrogen': 'Gemini 4 Hydrogen',
    'gemini-3.8-flash': 'Gemini 3.8 Flash',
    'gemini-3.6-flash': 'Gemini 3.6 Flash',
    'gemini-3.5-flash-lite': 'Gemini 3.5 Flash-Lite',
    'gemini-3.1-flash-lite': 'Gemini 3.1 Flash-Lite',
    'qwen-plus-character': 'Qwen Plus',
    'qwen-flash-character': 'Qwen Flash',
    'qwen-plus': 'Qwen Plus Semantic',
    'mock-fixed': 'Mock (Phát triển)',
  };
  return labels[model] ?? model;
}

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

export interface TaskStepView {
  id: string;
  position: number;
  code: string;
  arguments: Record<string, unknown> | null;
  dependency: string | null;
  state: string;
  requestId: string | null;
  permission: string | null;
  verifiedResult: Record<string, unknown> | null;
  errorCode: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface StructuredGoal {action:string;browser:string;searchTarget:string;searchContext:string;output:string;allowOpenVideo:boolean;allowPlayback:boolean;ambiguous:boolean;}
export interface TaskView {
  goal?:StructuredGoal|null;
  id: string;
  conversationId: string;
  input: string;
  planVersion: number;
  state: string;
  result: string | null;
  deadline: string | null;
  createdAt: string;
  updatedAt: string;
  steps: TaskStepView[];
}

export interface Turn {
  id: string;
  provider: Provider;
  model: string;
  actualModel?: string | null;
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
    return this.http
      .get<{ defaultProvider: Provider; defaultModel: ChatModel; providers: ProviderStatus[] }>(
        '/api/v1/ai/providers/status',
      )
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

  task(id: string) {
    return this.http.get<TaskView>('/api/v1/ai/tasks/' + encodeURIComponent(id)).pipe(timeout(5000));
  }

  send(id: string, message: SendMessage, key: string) {
    return this.auth.mutate<Turn>('POST', this.path(id) + '/messages', message, {
      'Idempotency-Key': key,
    });
  }

  cancel(id: string) {
    return this.auth.mutate<Turn>('POST', '/api/v1/ai/turns/' + encodeURIComponent(id) + '/cancel');
  }

  private path(id: string): string {
    return '/api/v1/conversations/' + encodeURIComponent(id);
  }
}
