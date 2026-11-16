import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { catchError, map, of, switchMap } from 'rxjs';

import { AuthService } from '../services/auth-service';

export const ownerGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  const router = inject(Router);
  return auth.me().pipe(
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
