import { inject } from '@angular/core';
import { ActivatedRouteSnapshot, CanActivateChildFn, CanActivateFn, Router } from '@angular/router';
import { catchError, map, of, switchMap } from 'rxjs';

import { AuthService } from '../auth.service';
import { Role, hasRole, homepageForRole } from '../roles';

function currentUser(authService: AuthService) {
  return authService.isAuthenticated()
    ? authService.getCurrentUser()
    : authService.refresh().pipe(switchMap(() => authService.getCurrentUser()));
}

/**
 * Lets a signed-in user through when their role is in the route's `data.roles`.
 * A route without `data.roles` is open to any signed-in user.
 */
export const roleGuard: CanActivateFn & CanActivateChildFn = (route: ActivatedRouteSnapshot) => {
  const authService = inject(AuthService);
  const router = inject(Router);
  const roles = route.data['roles'] as readonly Role[] | undefined;

  return currentUser(authService).pipe(
    map((user) =>
      hasRole(user, roles) ? true : router.createUrlTree([homepageForRole(user.role)]),
    ),
    catchError(() => {
      authService.clearSession();
      return of(router.createUrlTree(['/login']));
    }),
  );
};

export const roleHomeGuard: CanActivateFn = () => {
  const authService = inject(AuthService);
  const router = inject(Router);

  return currentUser(authService).pipe(
    map((user) => router.createUrlTree([homepageForRole(user.role)])),
    catchError(() => {
      authService.clearSession();
      return of(router.createUrlTree(['/login']));
    }),
  );
};
