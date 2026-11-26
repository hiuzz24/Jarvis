
import { inject, Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { AuthService } from './auth-service';
export interface GeminiConfig {
  enabled: boolean; freeTierConfirmed: boolean; chatProvider: 'qwen' | 'gemini';
  chatModel: string; plannerModel: string; autoFallback: boolean; temporaryFallback: boolean;
  modelOrder: string[]; enabledModels: string[];
}
export interface GeminiView {
  config: GeminiConfig; credentialConfigured: boolean; projectRef: string; currentModel: string | null;
  nextPacificReset: string; resetZone: string; localZone: string;
  models: { model: string; estimatedRpm: number; estimatedTpm: number; estimatedRpd: number;
    observedRequests: number; estimatedRemaining: number; confirmedUnavailable: string | null;
    nextReset: string | null; lastError: string | null }[];
}
@Injectable({providedIn:'root'})
export class GeminiService {
  private readonly http=inject(HttpClient);
  private readonly auth=inject(AuthService);
  get(){return this.http.get<GeminiView>('/api/v1/ai/gemini/settings');}
  save(config:GeminiConfig){return this.auth.mutate<GeminiView>('PUT','/api/v1/ai/gemini/settings',config);}
}
