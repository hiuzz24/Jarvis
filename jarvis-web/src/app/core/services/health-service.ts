import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, map, Observable, of, timeout } from 'rxjs';

import { ApplicationHealth, LiveStatus } from '../models/health';

@Injectable({ providedIn: 'root' })
export class HealthService {
  private readonly http = inject(HttpClient);

  application(): Observable<ApplicationHealth | null> {
    return this.http.get<ApplicationHealth>('/api/v1/health').pipe(
      timeout(5000),
      map((health) => (
        health?.status === 'UP' &&
        health.application === 'JARVIS' &&
        typeof health.version === 'string' ? health : null
      )),
      catchError(() => of(null)),
    );
  }

  database(): Observable<LiveStatus> {
    return this.http.get<{ status: string }>('/api/v1/actuator/health/db').pipe(
      timeout(5000),
      map((health) => health?.status === 'UP' ? 'UP' as const : 'UNAVAILABLE' as const),
      catchError((error: unknown) => of(
        error instanceof HttpErrorResponse &&
        error.status === 503 &&
        (error.error?.status === 'DOWN' || error.error?.status === 'OUT_OF_SERVICE')
          ? 'DOWN' as const
          : 'UNAVAILABLE' as const,
      )),
    );
  }
}
