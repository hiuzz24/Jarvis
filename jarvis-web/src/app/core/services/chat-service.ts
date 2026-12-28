import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { timeout } from 'rxjs';

import { ToolRequest } from '../models/tool';
import { AuthService } from './auth-service';
import { PROJECTION_SCHEMA } from '../skydive/skydive-projection';

import { ChatModel, Provider } from '../models/ai-models';
export { modelDisplayName, providerForModel, providerDisplayName } from '../models/ai-models';
export type { ChatModel, Provider } from '../models/ai-models';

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
  nexaAction?: string | null;
  status: 'QUEUED' | 'RUNNING' | 'WAITING_TOOL' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
  errorCode: string | null;
  input: string;
  reply: string | null;
  briefReply?: string | null;
  toolResult: string | null;
  inputTokens: number | null;
  outputTokens: number | null;
  tool: ToolRequest | null;
}

export type DesktopExecutionMode = 'GUIDE' | 'BACKGROUND' | 'DRIVE';

export interface SendMessage {
  content: string;
  provider: Provider;
  model: ChatModel;
  deviceId: string | null;
  cloudConsent: boolean;
  executionMode?: DesktopExecutionMode;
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

  takeNexaAction(conversationId: string, id: string, deviceId: string | null, allow: boolean) {
    return this.auth.mutate<{ action: string; text?: string } | null>('POST',
      this.path(conversationId) + '/messages/' + encodeURIComponent(id) + '/nexa-action', { deviceId, allow });
  }

  send(id: string, message: SendMessage, key: string) {
    return this.auth.mutate<Turn>('POST', this.path(id) + '/messages', message, {
      'Idempotency-Key': key,
    });
  }

  getExecutionMode() {
    return this.http.get<{ mode: DesktopExecutionMode }>('/api/v1/ai/execution-mode').pipe(timeout(5000));
  }

  projection(conversationId?: string | null) {
    const query = '?projectionSchema=' + PROJECTION_SCHEMA +
      (conversationId ? '&conversationId=' + encodeURIComponent(conversationId) : '');
    return this.http.get<import('../skydive/skydive-projection').CoordinatorProjection>(
      '/api/v1/ai/projection' + query,
    ).pipe(timeout(5000));
  }

  setExecutionMode(mode: DesktopExecutionMode) {
    return this.auth.mutate<{ mode: DesktopExecutionMode }>('PUT', '/api/v1/ai/execution-mode', { mode });
  }

  pause(id: string, deviceId: string) {
    return this.auth.mutate<import('../skydive/skydive-projection').CoordinatorProjection>(
      'POST', '/api/v1/ai/turns/' + encodeURIComponent(id) + '/pause?projectionSchema=' + PROJECTION_SCHEMA, { deviceId });
  }

  resume(id: string, deviceId: string, key: string, cloudConsent: boolean) {
    return this.auth.mutate<Turn>('POST', '/api/v1/ai/turns/' + encodeURIComponent(id) + '/resume',
      { deviceId, cloudConsent }, { 'Idempotency-Key': key });
  }

  chooseWindow(id: string, deviceId: string, key: string, choice: 'ALLOW' | 'KEEP', cloudConsent: boolean) {
    return this.auth.mutate<Turn>('POST', '/api/v1/ai/turns/' + encodeURIComponent(id) + '/window-choice',
      { deviceId, choice, cloudConsent }, { 'Idempotency-Key': key });
  }

  cancel(id: string) {
    return this.auth.mutate<Turn>('POST', '/api/v1/ai/turns/' + encodeURIComponent(id) + '/cancel');
  }

  private path(id: string): string {
    return '/api/v1/conversations/' + encodeURIComponent(id);
  }
}
