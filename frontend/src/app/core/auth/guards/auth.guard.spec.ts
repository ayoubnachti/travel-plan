import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, UrlTree } from '@angular/router';
import { Observable, firstValueFrom, of, throwError } from 'rxjs';

import { AuthService } from '../auth.service';
import { CurrentUser, TokenResponse } from '../auth.models';
import { Role } from '../roles';
import { roleGuard, roleHomeGuard } from './auth.guard';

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

  function runHomeGuard(): Promise<boolean | UrlTree> {
    return firstValueFrom(
      TestBed.runInInjectionContext(() => roleHomeGuard({} as never, {} as never)) as Observable<
        boolean | UrlTree
      >,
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
  });

  it('should redirect a manager away from an admin-only route to Travels', async () => {
    currentUser = { id: 'manager-1', username: 'manager', role: 'TRAVEL_MANAGER' };

    expect(await runGuard({ roles: ['ADMIN'] })).toEqual({ commands: ['/travels'] });
  });

  it('should send the root route to the current role homepage', async () => {
    expect(await runHomeGuard()).toEqual({ commands: ['/users'] });

    currentUser = { id: 'manager-1', username: 'manager', role: 'TRAVEL_MANAGER' };
    expect(await runHomeGuard()).toEqual({ commands: ['/travels'] });

    currentUser = { id: 'user-2', username: 'traveler', role: 'TRAVELER' };
    expect(await runHomeGuard()).toEqual({ commands: ['/browse'] });
  });

  it('should allow any signed-in user on a route without roles', async () => {
    currentUser = { id: 'user-2', username: 'traveler', role: 'TRAVELER' };

    expect(await runGuard()).toBe(true);
    expect(await runGuard({ roles: [] })).toBe(true);
  });

  it('should restore the session when no access token exists', async () => {
    isAuthenticated = false;

    const result = await runGuard({ roles: ['ADMIN'] });

    expect(refreshCalls).toBe(1);
    expect(result).toBe(true);
  });

  it('should clear the session and redirect when there is no session to restore', async () => {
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
});
