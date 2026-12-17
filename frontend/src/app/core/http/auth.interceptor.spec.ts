import {
  HttpClient,
  HttpErrorResponse,
  provideHttpClient,
  withInterceptors,
} from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { of, throwError } from 'rxjs';

import { AuthService } from '../auth/auth.service';
import { authInterceptor } from './auth.interceptor';

describe('authInterceptor', () => {
  let httpTesting: HttpTestingController;
  let accessToken: string | null;
  let refreshCalls: number;
  let clearSessionCalls: number;
  let refreshShouldFail: boolean;
  let navigateCalls: unknown[][];

  const routerMock = {
    navigate: (commands: unknown[]) => {
      navigateCalls.push(commands);
      return Promise.resolve(true);
    },
  };

  const authServiceMock = {
    getAccessToken: () => accessToken,
    refresh: () => {
      refreshCalls++;

      if (refreshShouldFail) {
        return throwError(
          () =>
            new HttpErrorResponse({
              status: 401,
              statusText: 'Unauthorized',
            }),
        );
      }

      accessToken = 'new-access-token';

      return of({
        accessToken: 'new-access-token',
        tokenType: 'Bearer' as const,
        expiresIn: 900,
      });
    },
    clearSession: () => {
      clearSessionCalls++;
      accessToken = null;
    },
  };

  beforeEach(() => {
    accessToken = 'test-access-token';
    refreshCalls = 0;
    clearSessionCalls = 0;
    refreshShouldFail = false;
    navigateCalls = [];

    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        {
          provide: AuthService,
          useValue: authServiceMock,
        },
        { provide: Router, useValue: routerMock },
      ],
    });

    httpTesting = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTesting.verify();
  });

  it('should add the Bearer token to protected API requests', () => {
    const http = TestBed.inject(HttpClient);

    http.get('/api/users').subscribe();

    const request = httpTesting.expectOne('/api/users');

    expect(request.request.headers.get('Authorization')).toBe('Bearer test-access-token');

    request.flush([]);
  });

  it('should not add the token to authentication endpoints', () => {
    const http = TestBed.inject(HttpClient);

    http.post('/api/auth/login', {}).subscribe();

    const request = httpTesting.expectOne('/api/auth/login');

    expect(request.request.headers.has('Authorization')).toBe(false);

    request.flush({});
  });

  it('should not add the token to external requests', () => {
    const http = TestBed.inject(HttpClient);

    http.get('https://example.com/data').subscribe();

    const request = httpTesting.expectOne('https://example.com/data');

    expect(request.request.headers.has('Authorization')).toBe(false);

    request.flush({});
  });

  it('should not add an Authorization header when no token exists', () => {
    accessToken = null;

    const http = TestBed.inject(HttpClient);

    http.get('/api/users').subscribe();

    const request = httpTesting.expectOne('/api/users');

    expect(request.request.headers.has('Authorization')).toBe(false);

    request.flush([]);
  });

  it('should refresh and retry a protected request after 401', () => {
    const http = TestBed.inject(HttpClient);
    let result: unknown;

    http.get('/api/users').subscribe((response) => {
      result = response;
    });

    const firstRequest = httpTesting.expectOne('/api/users');

    expect(firstRequest.request.headers.get('Authorization')).toBe('Bearer test-access-token');

    firstRequest.flush({ detail: 'Token expired' }, { status: 401, statusText: 'Unauthorized' });

    const retryRequest = httpTesting.expectOne('/api/users');

    expect(retryRequest.request.headers.get('Authorization')).toBe('Bearer new-access-token');

    retryRequest.flush([{ id: 'user-1' }]);

    expect(result).toEqual([{ id: 'user-1' }]);
    expect(refreshCalls).toBe(1);
    expect(clearSessionCalls).toBe(0);
  });

  it('should clear the session and go to login when refresh fails', () => {
    refreshShouldFail = true;

    const http = TestBed.inject(HttpClient);
    let receivedError: unknown;

    http.get('/api/users').subscribe({
      error: (error: unknown) => {
        receivedError = error;
      },
    });

    httpTesting
      .expectOne('/api/users')
      .flush({ detail: 'Token expired' }, { status: 401, statusText: 'Unauthorized' });

    expect(refreshCalls).toBe(1);
    expect(clearSessionCalls).toBe(1);
    expect(navigateCalls).toEqual([['/login']]);
    expect(receivedError).toBeInstanceOf(HttpErrorResponse);
    expect((receivedError as HttpErrorResponse).status).toBe(401);
    httpTesting.expectNone('/api/users');
  });

  it('should pass a non-401 error of the retried request through and keep the session', () => {
    const http = TestBed.inject(HttpClient);
    let receivedError: unknown;

    http.delete('/api/users/manager-1').subscribe({
      error: (error: unknown) => {
        receivedError = error;
      },
    });

    httpTesting
      .expectOne('/api/users/manager-1')
      .flush({ detail: 'Token expired' }, { status: 401, statusText: 'Unauthorized' });
    httpTesting
      .expectOne('/api/users/manager-1')
      .flush(
        { detail: 'This manager still has travels.' },
        { status: 409, statusText: 'Conflict' },
      );

    expect(refreshCalls).toBe(1);
    expect(clearSessionCalls).toBe(0);
    expect(navigateCalls).toEqual([]);
    expect((receivedError as HttpErrorResponse).status).toBe(409);
    expect((receivedError as HttpErrorResponse).error.detail).toBe(
      'This manager still has travels.',
    );
  });

  it('should not refresh again when the retried request returns 401', () => {
    const http = TestBed.inject(HttpClient);
    let receivedError: unknown;

    http.get('/api/users').subscribe({
      error: (error: unknown) => {
        receivedError = error;
      },
    });

    httpTesting
      .expectOne('/api/users')
      .flush({ detail: 'Token expired' }, { status: 401, statusText: 'Unauthorized' });

    httpTesting
      .expectOne('/api/users')
      .flush({ detail: 'Token still invalid' }, { status: 401, statusText: 'Unauthorized' });

    expect(refreshCalls).toBe(1);
    expect(clearSessionCalls).toBe(1);
    expect(navigateCalls).toEqual([['/login']]);
    expect(receivedError).toBeInstanceOf(HttpErrorResponse);
  });
});
