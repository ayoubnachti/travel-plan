import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { catchError, map, of, switchMap } from 'rxjs';

import { AuthService } from '../auth.service';

export const authGuard: CanActivateFn = () => {
  const authService = inject(AuthService);
  const router = inject(Router);

  const currentUser$ = authService.isAuthenticated()
    ? authService.getCurrentUser()
    : authService.refresh().pipe(switchMap(() => authService.getCurrentUser()));

  return currentUser$.pipe(
    map((user) => (user.role === 'ADMIN' ? true : router.createUrlTree(['/login']))),
    catchError(() => {
      authService.clearSession();
      return of(router.createUrlTree(['/login']));
    }),
  );
};
