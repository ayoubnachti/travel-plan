import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { AuthService } from './auth.service';
import { CurrentUser, TokenResponse } from './auth.models';

describe('AuthService', () => {
  let service: AuthService;
  let httpTesting: HttpTestingController;

  const tokenResponse: TokenResponse = {
    accessToken: 'test-access-token',
    tokenType: 'Bearer',
    expiresIn: 900,
  };

  const currentUser: CurrentUser = {
    id: 'user-1',
    username: 'admin',
    role: 'ADMIN',
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), AuthService],
    });

    service = TestBed.inject(AuthService);
    httpTesting = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTesting.verify();
  });

  it('should login and fetch the current user', () => {
    let result: CurrentUser | undefined;

    service.login({ username: 'admin', password: 'password' }).subscribe((user) => {
      result = user;
    });

    const loginRequest = httpTesting.expectOne('/api/auth/login');

    expect(loginRequest.request.method).toBe('POST');
    expect(loginRequest.request.body).toEqual({
      username: 'admin',
      password: 'password',
    });
    expect(loginRequest.request.withCredentials).toBe(true);

    loginRequest.flush(tokenResponse);

    const userRequest = httpTesting.expectOne('/api/users/me');

    expect(userRequest.request.method).toBe('GET');
    userRequest.flush(currentUser);

    expect(result).toEqual(currentUser);
    expect(service.getAccessToken()).toBe(tokenResponse.accessToken);
    expect(service.isAuthenticated()).toBe(true);
  });

  it('should register, accept HTTP 201 and establish the authenticated session', () => {
    let result: CurrentUser | undefined;
    const requestBody = {
      username: 'salma',
      email: 'salma@example.com',
      fullName: 'Salma Idrissi',
      password: 'a-valid-password',
    };

    service.register(requestBody).subscribe((user) => {
      result = user;
    });

    const registerRequest = httpTesting.expectOne('/api/auth/register');
    expect(registerRequest.request.method).toBe('POST');
    expect(registerRequest.request.body).toEqual(requestBody);
    expect(registerRequest.request.withCredentials).toBe(true);
    registerRequest.flush(tokenResponse, { status: 201, statusText: 'Created' });

    httpTesting.expectOne('/api/users/me').flush({
      id: 'user-2',
      username: 'salma',
      role: 'TRAVELER',
    });

    expect(result).toEqual({ id: 'user-2', username: 'salma', role: 'TRAVELER' });
    expect(service.getAccessToken()).toBe(tokenResponse.accessToken);
    expect(service.isAuthenticated()).toBe(true);
  });

  it('should refresh the access token using credentials', () => {
    let result: TokenResponse | undefined;

    service.refresh().subscribe((response) => {
      result = response;
    });

    const request = httpTesting.expectOne('/api/auth/refresh');

    expect(request.request.method).toBe('POST');
    expect(request.request.withCredentials).toBe(true);

    request.flush(tokenResponse);

    expect(result).toEqual(tokenResponse);
    expect(service.getAccessToken()).toBe(tokenResponse.accessToken);
  });

  it('should share one refresh request between concurrent subscribers', () => {
    let firstResult: TokenResponse | undefined;
    let secondResult: TokenResponse | undefined;

    service.refresh().subscribe((response) => {
      firstResult = response;
    });

    service.refresh().subscribe((response) => {
      secondResult = response;
    });

    const requests = httpTesting.match('/api/auth/refresh');

    expect(requests.length).toBe(1);

    requests[0].flush(tokenResponse);

    expect(firstResult).toEqual(tokenResponse);
    expect(secondResult).toEqual(tokenResponse);
  });

  it('should clear the session when refresh fails', () => {
    service.login({ username: 'admin', password: 'password' }).subscribe();

    httpTesting.expectOne('/api/auth/login').flush(tokenResponse);
    httpTesting.expectOne('/api/users/me').flush(currentUser);

    expect(service.isAuthenticated()).toBe(true);

    service.refresh().subscribe({
      error: () => {
        expect(service.getAccessToken()).toBeNull();
        expect(service.isAuthenticated()).toBe(false);
      },
    });

    httpTesting
      .expectOne('/api/auth/refresh')
      .flush({ detail: 'Refresh token is invalid' }, { status: 401, statusText: 'Unauthorized' });
  });

  it('TP-110: deletes my account with DELETE /api/users/me and clears the session on 204', () => {
    service.login({ username: 'admin', password: 'password' }).subscribe();
    httpTesting.expectOne('/api/auth/login').flush(tokenResponse);
    httpTesting.expectOne('/api/users/me').flush(currentUser);

    service.deleteAccount().subscribe();
    const request = httpTesting.expectOne('/api/users/me');
    expect(request.request.method).toBe('DELETE');
    expect(request.request.withCredentials).toBe(true);
    request.flush(null, { status: 204, statusText: 'No Content' });

    expect(service.isAuthenticated()).toBe(false);
    expect(service.getCurrentUserSnapshot()).toBeNull();
  });

  it('TP-110: keeps the session when deleting my account is refused', () => {
    service.login({ username: 'admin', password: 'password' }).subscribe();
    httpTesting.expectOne('/api/auth/login').flush(tokenResponse);
    httpTesting.expectOne('/api/users/me').flush(currentUser);
    let failed = false;

    service.deleteAccount().subscribe({ error: () => (failed = true) });
    httpTesting
      .expectOne('/api/users/me')
      .flush({ detail: 'Last ADMIN' }, { status: 409, statusText: 'Conflict' });

    expect(failed).toBe(true);
    expect(service.isAuthenticated()).toBe(true);
  });

  it('should clear the session after logout, even when the request fails', () => {
    service.login({ username: 'admin', password: 'password' }).subscribe();

    httpTesting.expectOne('/api/auth/login').flush(tokenResponse);
    httpTesting.expectOne('/api/users/me').flush(currentUser);

    service.logout().subscribe();

    const request = httpTesting.expectOne('/api/auth/logout');

    expect(request.request.method).toBe('POST');
    expect(request.request.withCredentials).toBe(true);

    request.flush(
      { detail: 'Service unavailable' },
      { status: 503, statusText: 'Service Unavailable' },
    );

    expect(service.getAccessToken()).toBeNull();
    expect(service.isAuthenticated()).toBe(false);
  });

  it('should reuse the current user from memory', () => {
    let firstResult: CurrentUser | undefined;
    let secondResult: CurrentUser | undefined;

    service.getCurrentUser().subscribe((user) => {
      firstResult = user;
    });

    httpTesting.expectOne('/api/users/me').flush(currentUser);

    service.getCurrentUser().subscribe((user) => {
      secondResult = user;
    });

    expect(firstResult).toEqual(currentUser);
    expect(secondResult).toEqual(currentUser);

    httpTesting.expectNone('/api/users/me');
  });
});
