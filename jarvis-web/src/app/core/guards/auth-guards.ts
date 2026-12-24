import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { catchError, map, of, switchMap } from 'rxjs';

import { AuthService } from '../services/auth-service';

export const ownerGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  const router = inject(Router);
  // Only the main native WebView receives a ticket. Never put it in URLs or storage.
  const host = window as Window & { __nexaOwnerBoot?: string };
  const proof = host.__nexaOwnerBoot;
  delete host.__nexaOwnerBoot;
  const owner = proof && /^[0-9a-f]{64}$/.test(proof) &&
    location.origin === 'http://127.0.0.1:8080' && location.pathname === '/' &&
    new URLSearchParams(location.search).has('nexaBoot')
    ? auth.mutate('POST', '/api/v1/auth/desktop', {proof}).pipe(catchError(() => auth.me()))
    : auth.me();
  return owner.pipe(
    map(() => true),
    catchError(() => auth.setupStatus().pipe(
      map(({ configured }) => router.createUrlTree([configured ? '/login' : '/setup'])),
      catchError(() => of(router.createUrlTree(['/login']))),
    )),
  );
};

export const publicGuard: CanActivateFn = (route) => {
  const auth = inject(AuthService);
  const router = inject(Router);
  return auth.setupStatus().pipe(
    switchMap(({ configured }) => {
      const expected = configured ? '/login' : '/setup';
      if (route.routeConfig?.path !== expected.slice(1)) {
        return of(router.createUrlTree([expected]));
      }
      return auth.me().pipe(
        map(() => router.createUrlTree(['/'])),
        catchError(() => of(true)),
      );
    }),
    catchError(() => of(true)),
  );
};
