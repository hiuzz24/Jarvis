import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { timeout } from 'rxjs';
import { CommandIssueView } from '../models/command-issues';
import { AuthService } from './auth-service';

@Injectable({ providedIn: 'root' })
export class CommandIssueService {
  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);
  list(days: number, includeReviewed: boolean, deviceId?: string) {
    let params = new HttpParams().set('days', days).set('includeReviewed', includeReviewed);
    if (deviceId) params = params.set('deviceId', deviceId);
    return this.http.get<CommandIssueView>('/api/v1/ai/issues', { params }).pipe(timeout(10_000));
  }
  report(id: string) { return this.auth.mutate<void>('POST', '/api/v1/ai/issues/' + encodeURIComponent(id) + '/report'); }
  review(requestIds: string[], reviewed: boolean) {
    return this.auth.mutate<void>('PUT', '/api/v1/ai/issues/review', { requestIds, reviewed });
  }
}
