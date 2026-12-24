import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { timeout } from 'rxjs';

import { ActionMode, ToolArguments, ToolDefinition, ToolPermission, ToolRequest } from '../models/tool';
import { AuthService } from './auth-service';

export const openApplication = 'open_application';

export interface AiAutoApproveState {
  deviceId: string;
  enabled: boolean;
}

@Injectable({ providedIn: 'root' })
export class ToolService {
  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);

  list() {
    return this.http.get<ToolDefinition[]>('/api/v1/tools').pipe(timeout(5000));
  }

  permissions(device: string) {
    return this.http.get<ToolPermission[]>('/api/v1/devices/' + encodeURIComponent(device) + '/permissions')
      .pipe(timeout(5000));
  }

  aiAutoApprove(device: string) {
    return this.http.get<AiAutoApproveState>(
      '/api/v1/devices/' + encodeURIComponent(device) + '/ai-auto-approve',
    ).pipe(timeout(5000));
  }

  setAiAutoApprove(device: string, enabled: boolean) {
    return this.auth.mutate<AiAutoApproveState>(
      'PUT',
      '/api/v1/devices/' + encodeURIComponent(device) + '/ai-auto-approve',
      { enabled },
    );
  }

  setPermission(device: string, allowed: boolean, code = openApplication) {
    return this.auth.mutate<ToolPermission>('PUT',
      '/api/v1/devices/' + encodeURIComponent(device) + '/permissions/' + encodeURIComponent(code), { allowed });
  }

  setPolicy(device: string, code: string, mode: ActionMode, trustedUrl?: string, scope?: Record<string, number>) {
    return this.auth.mutate<ToolPermission>('PUT',
      '/api/v1/devices/' + encodeURIComponent(device) + '/permissions/' + encodeURIComponent(code) + '/policy',
      { mode, trustedUrl, scope });
  }

  openNotepad(deviceId: string, key: string) {
    return this.request(deviceId, openApplication, { appKey: 'notepad' }, key);
  }

  request(deviceId: string, toolCode: string, args: ToolArguments, key: string) {
    return this.auth.mutate<ToolRequest>('POST', '/api/v1/tool-requests',
      { deviceId, toolCode, arguments: args }, { 'Idempotency-Key': key });
  }

  decide(approval: string, allow: boolean | 'trust') {
    return this.auth.mutate<ToolRequest>('POST',
      '/api/v1/approvals/' + encodeURIComponent(approval) + '/' + (allow === 'trust' ? 'trust' : allow ? 'approve' : 'deny'));
  }
}
