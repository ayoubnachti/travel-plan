import { beforeEach, describe, expect, it } from 'vitest';
import { TestBed } from '@angular/core/testing';
import {
  ActivatedRouteSnapshot,
  CanActivateFn,
  CanMatchFn,
  Router,
  UrlTree,
} from '@angular/router';
import { Observable, firstValueFrom, of, throwError } from 'rxjs';

import { CurrentUser, TokenResponse } from '../auth.models';
import { AuthService } from '../auth.service';
import { Role } from '../roles';
import { guestGuard, homeGuard, roleGuard, roleMatchGuard } from './auth.guard';

describe('roleGuard', () => {
  let isAuthenticated: boolean;
  let currentUser: CurrentUser;
  let refreshCalls: number;
  let clearSessionCalls: number;
  let refreshShouldFail: boolean;

  const routerMock = {
    createUrlTree: (commands: string[]) => ({ commands }) as unknown as UrlTree,
  };

  const authServiceMock = {
    isAuthenticated: () => isAuthenticated,
    getCurrentUser: () => of(currentUser),
    refresh: () => {
      refreshCalls++;

      if (refreshShouldFail) {
        return throwError(() => new Error('Refresh failed'));
      }

      return of({
        accessToken: 'restored-token',
        tokenType: 'Bearer',
        expiresIn: 900,
      } satisfies TokenResponse);
    },
    clearSession: () => {
      clearSessionCalls++;
    },
  };

  /** Runs the guard for a route with this `data`, as canActivateChild does for a child route. */
  function runGuard(data: { roles?: readonly Role[] } = {}): Promise<boolean | UrlTree> {
    const route = { data } as unknown as ActivatedRouteSnapshot;

    return firstValueFrom(
      TestBed.runInInjectionContext(() => roleGuard(route, {} as never)) as Observable<
        boolean | UrlTree
      >,
    );
  }

  function runStandaloneGuard(guard: CanActivateFn): Promise<boolean | UrlTree> {
    return firstValueFrom(
      TestBed.runInInjectionContext(() => guard({} as never, {} as never)) as Observable<
        boolean | UrlTree
      >,
    );
  }

  function runMatchGuard(roles: readonly Role[]): Promise<boolean | UrlTree> {
    return firstValueFrom(
      TestBed.runInInjectionContext(() =>
        (roleMatchGuard as CanMatchFn)({ data: { roles } } as never, [], {} as never),
      ) as Observable<boolean | UrlTree>,
    );
  }

  beforeEach(() => {
    isAuthenticated = true;
    currentUser = {
      id: 'user-1',
      username: 'admin',
      role: 'ADMIN',
    };
    refreshCalls = 0;
    clearSessionCalls = 0;
    refreshShouldFail = false;

    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: authServiceMock },
        { provide: Router, useValue: routerMock },
      ],
    });
  });

  it('should allow a user whose role is in the route roles', async () => {
    const result = await runGuard({ roles: ['ADMIN'] });

    expect(result).toBe(true);
    expect(refreshCalls).toBe(0);
  });

  it('should allow any listed role, not only ADMIN', async () => {
    currentUser = { id: 'user-3', username: 'manager', role: 'TRAVEL_MANAGER' };

    const result = await runGuard({ roles: ['ADMIN', 'TRAVEL_MANAGER'] });

    expect(result).toBe(true);
  });

  it('should redirect an unauthorized user to their role homepage', async () => {
    currentUser = { id: 'user-2', username: 'traveler', role: 'TRAVELER' };

    const result = await runGuard({ roles: ['ADMIN'] });

    expect(result).toEqual({ commands: ['/browse'] });
    expect(clearSessionCalls).toBe(0);

    currentUser = { id: 'user-3', username: 'manager', role: 'TRAVEL_MANAGER' };
    expect(await runGuard({ roles: ['ADMIN'] })).toEqual({ commands: ['/travels'] });
  });

  it('should apply the role hierarchy to route access', async () => {
    currentUser = { id: 'user-2', username: 'traveler', role: 'TRAVELER' };
    expect(await runGuard({ roles: ['TRAVELER'] })).toBe(true);

    currentUser = { id: 'user-3', username: 'manager', role: 'TRAVEL_MANAGER' };
    expect(await runGuard({ roles: ['TRAVELER'] })).toBe(true);
    expect(await runGuard({ roles: ['TRAVEL_MANAGER'] })).toBe(true);

    currentUser = { id: 'user-1', username: 'admin', role: 'ADMIN' };
    expect(await runGuard({ roles: ['TRAVEL_MANAGER'] })).toBe(true);
  });

  it('should select a page variant only when its required role is met', async () => {
    currentUser = { id: 'user-3', username: 'manager', role: 'TRAVEL_MANAGER' };
    expect(await runMatchGuard(['ADMIN'])).toBe(false);
    expect(await runMatchGuard(['TRAVEL_MANAGER'])).toBe(true);

    currentUser = { id: 'user-1', username: 'admin', role: 'ADMIN' };
    expect(await runMatchGuard(['ADMIN'])).toBe(true);
    expect(await runMatchGuard(['TRAVEL_MANAGER'])).toBe(true);
  });

  it('should allow any signed-in user when no route roles are specified', async () => {
    currentUser = { id: 'user-2', username: 'traveler', role: 'TRAVELER' };

    expect(await runGuard()).toBe(true);
    expect(await runGuard({ roles: [] })).toBe(true);
  });

  it('should restore the session before checking a protected route', async () => {
    isAuthenticated = false;

    const result = await runGuard({ roles: ['ADMIN'] });

    expect(refreshCalls).toBe(1);
    expect(result).toBe(true);
  });

  it('should clear the session and redirect unauthenticated protected routes to login', async () => {
    isAuthenticated = false;
    refreshShouldFail = true;

    const result = await runGuard({ roles: ['ADMIN'] });

    expect(refreshCalls).toBe(1);
    expect(clearSessionCalls).toBe(1);
    expect(result).toEqual({ commands: ['/login'] });
  });

  it('should redirect without a session even on a route without roles', async () => {
    isAuthenticated = false;
    refreshShouldFail = true;

    expect(await runGuard()).toEqual({ commands: ['/login'] });
  });

  it('should redirect authenticated users away from login and registration', async () => {
    currentUser = { id: 'user-3', username: 'manager', role: 'TRAVEL_MANAGER' };

    expect(await runStandaloneGuard(guestGuard)).toEqual({ commands: ['/travels'] });
  });

  it('should allow login and registration when no session can be restored', async () => {
    isAuthenticated = false;
    refreshShouldFail = true;

    expect(await runStandaloneGuard(guestGuard)).toBe(true);
    expect(clearSessionCalls).toBe(1);
  });

  it.each([
    ['TRAVELER', '/browse'],
    ['TRAVEL_MANAGER', '/travels'],
    ['ADMIN', '/users'],
  ] as const)('should send root navigation for %s to %s', async (role, path) => {
    currentUser = { id: 'user-1', username: 'person', role };

    expect(await runStandaloneGuard(homeGuard)).toEqual({ commands: [path] });
  });

  it('should send unauthenticated root navigation to login', async () => {
    isAuthenticated = false;
    refreshShouldFail = true;

    expect(await runStandaloneGuard(homeGuard)).toEqual({ commands: ['/login'] });
  });
});
