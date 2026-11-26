import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable, switchMap, timeout } from 'rxjs';

export interface Owner {
  id: string;
  username: string;
}

export interface Credentials {
  username: string;
  password: string;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);

  setupStatus() {
    return this.http.get<{ configured: boolean }>('/api/v1/setup/status').pipe(timeout(5000));
  }

  me() {
    return this.http.get<Owner>('/api/v1/auth/me').pipe(timeout(5000));
  }

  setup(credentials: Credentials) {
    return this.mutate<Owner>('POST', '/api/v1/setup/owner', credentials);
  }

  login(credentials: Credentials) {
    return this.mutate<Owner>('POST', '/api/v1/auth/login', credentials);
  }

  logout() {
    return this.mutate<void>('POST', '/api/v1/auth/logout');
  }

  mutate<T>(method: 'POST' | 'DELETE' | 'PUT', path: string, body?: object,
      headers: Record<string, string> = {}): Observable<T> {
    return this.http.get<{ headerName: string; token: string }>('/api/v1/auth/csrf').pipe(
      switchMap(({ headerName, token }) => this.http.request<T>(method, path, {
        headers: new HttpHeaders(headers).set(headerName, token),
        body,
      })),
      timeout(10_000),
    );
  }
}

export function requestError(error: unknown, fallback: string): string {
  if (error instanceof HttpErrorResponse) {
    if (typeof error.error?.detail === 'string') {
      return error.error.detail;
    }
    if (error.status === 0 || error.status >= 500) {
      return 'JARVIS is unavailable. Check that the server is running.';
    }
    if (error.status === 403) {
      return 'This request was refused. Refresh the page and try again.';
    }
  }
  return fallback;
}
