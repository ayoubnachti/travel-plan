import { inject } from '@angular/core';
import {
  ActivatedRouteSnapshot,
  CanActivateChildFn,
  CanActivateFn,
  CanMatchFn,
  Router,
} from '@angular/router';
import { catchError, map, of, switchMap } from 'rxjs';

import { AuthService } from '../auth.service';
import { Role, hasRole, homePathForRole } from '../roles';

/**
 * Lets a signed-in user through when their role meets the route's minimum `data.roles`.
 */
export const roleGuard: CanActivateFn & CanActivateChildFn = (route: ActivatedRouteSnapshot) => {
  const authService = inject(AuthService);
  const router = inject(Router);
  const roles = route.data?.['roles'] as readonly Role[] | undefined;

  return resolveCurrentUser(authService).pipe(
    map((user) =>
      hasRole(user, roles) ? true : router.createUrlTree([homePathForRole(user.role)]),
    ),
    catchError(() => {
      authService.clearSession();
      return of(router.createUrlTree(['/login']));
    }),
  );
};

/** Selects a matching role-specific page when routes share the same URL. */
export const roleMatchGuard: CanMatchFn = (route) => {
  const authService = inject(AuthService);
  const router = inject(Router);
  const roles = route.data?.['roles'] as readonly Role[] | undefined;

  return resolveCurrentUser(authService).pipe(
    map((user) => hasRole(user, roles)),
    catchError(() => {
      authService.clearSession();
      return of(router.createUrlTree(['/login']));
    }),
  );
};

/** Public authentication pages redirect signed-in users to their role homepage. */
export const guestGuard: CanActivateFn = () => {
  const authService = inject(AuthService);
  const router = inject(Router);

  return resolveCurrentUser(authService).pipe(
    map((user) => router.createUrlTree([homePathForRole(user.role)])),
    catchError(() => {
      authService.clearSession();
      return of(true);
    }),
  );
};

/** The root URL resolves to the current user's role homepage. */
export const homeGuard: CanActivateFn = () => {
  const authService = inject(AuthService);
  const router = inject(Router);

  return resolveCurrentUser(authService).pipe(
    map((user) => router.createUrlTree([homePathForRole(user.role)])),
    catchError(() => {
      authService.clearSession();
      return of(router.createUrlTree(['/login']));
    }),
  );
};

function resolveCurrentUser(authService: AuthService) {
  const session$ = authService.isAuthenticated()
    ? of(null)
    : authService.refresh().pipe(map(() => null));

  return session$.pipe(switchMap(() => authService.getCurrentUser()));
}
