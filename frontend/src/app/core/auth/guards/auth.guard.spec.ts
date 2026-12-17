import { TestBed } from '@angular/core/testing';
import { Router, UrlTree } from '@angular/router';
import { firstValueFrom, of, throwError } from 'rxjs';

import { AuthService } from '../auth.service';
import { CurrentUser, TokenResponse } from '../auth.models';
import { authGuard } from './auth.guard';

describe('authGuard', () => {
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

  it('should allow an authenticated ADMIN', async () => {
    const result = await firstValueFrom(
      TestBed.runInInjectionContext(() => authGuard({} as never, {} as never)) as ReturnType<
        typeof of
      >,
    );

    expect(result).toBe(true);
    expect(refreshCalls).toBe(0);
  });

  it('should restore the session when no access token exists', async () => {
    isAuthenticated = false;

    const result = await firstValueFrom(
      TestBed.runInInjectionContext(() => authGuard({} as never, {} as never)) as ReturnType<
        typeof of
      >,
    );

    expect(refreshCalls).toBe(1);
    expect(result).toBe(true);
  });

  it('should redirect a non-ADMIN user to login', async () => {
    currentUser = {
      id: 'user-2',
      username: 'traveler',
      role: 'TRAVELER',
    };

    const result = await firstValueFrom(
      TestBed.runInInjectionContext(() => authGuard({} as never, {} as never)) as ReturnType<
        typeof of
      >,
    );

    expect(result).toEqual({ commands: ['/login'] });
    expect(clearSessionCalls).toBe(0);
  });

  it('should clear the session and redirect when refresh fails', async () => {
    isAuthenticated = false;
    refreshShouldFail = true;

    const result = await firstValueFrom(
      TestBed.runInInjectionContext(() => authGuard({} as never, {} as never)) as ReturnType<
        typeof of
      >,
    );

    expect(refreshCalls).toBe(1);
    expect(clearSessionCalls).toBe(1);
    expect(result).toEqual({ commands: ['/login'] });
  });
});
