import { HttpErrorResponse } from '@angular/common/http';
import { provideHttpClient } from '@angular/common/http';
import { Router, provideRouter } from '@angular/router';
import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';

import { AuthService } from '../../../core/auth/auth.service';
import { Login } from './login';

describe('Login', () => {
  let loginCalls: unknown[];
  let loginResponse$: Subject<unknown>;
  let logoutCalls: number;
  let logoutResponse$: Subject<void>;

  const authServiceMock = {
    login: (credentials: unknown) => {
      loginCalls.push(credentials);
      return loginResponse$.asObservable();
    },
    logout: () => {
      logoutCalls++;
      return logoutResponse$.asObservable();
    },
  };

  beforeEach(async () => {
    loginCalls = [];
    loginResponse$ = new Subject<unknown>();
    logoutCalls = 0;
    logoutResponse$ = new Subject<void>();

    await TestBed.configureTestingModule({
      imports: [Login],
      providers: [
        provideHttpClient(),
        provideRouter([
          { path: 'users', component: Login },
          { path: 'travels', component: Login },
          { path: 'browse', component: Login },
        ]),
        { provide: AuthService, useValue: authServiceMock },
      ],
    }).compileComponents();
  });

  it('should render the login form', () => {
    const fixture = TestBed.createComponent(Login);
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;

    expect(compiled.querySelector('form')).toBeTruthy();
    expect(compiled.querySelector('#username')).toBeTruthy();
    expect(compiled.querySelector('#password')).toBeTruthy();
    expect(compiled.textContent).toContain('Sign in to your account');
  });

  it('should mark required fields when submitted empty', () => {
    const fixture = TestBed.createComponent(Login);
    fixture.detectChanges();

    fixture.componentInstance.submit();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;

    expect(compiled.textContent).toContain('Username is required.');
    expect(compiled.textContent).toContain('Password is required.');
    expect(loginCalls).toHaveLength(0);
  });

  it('should call AuthService with valid credentials', () => {
    const fixture = TestBed.createComponent(Login);
    fixture.detectChanges();

    fixture.componentInstance.loginForm.setValue({
      username: 'admin',
      password: 'secret',
    });

    fixture.componentInstance.submit();

    expect(loginCalls).toEqual([{ username: 'admin', password: 'secret' }]);
    expect(fixture.componentInstance.loading()).toBe(true);
  });

  it('should show an invalid credentials message on 401', () => {
    const fixture = TestBed.createComponent(Login);
    fixture.detectChanges();

    fixture.componentInstance.loginForm.setValue({
      username: 'admin',
      password: 'wrong',
    });

    fixture.componentInstance.submit();

    loginResponse$.error(
      new HttpErrorResponse({
        status: 401,
        statusText: 'Unauthorized',
      }),
    );

    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Invalid username or password.');
    expect(fixture.componentInstance.loading()).toBe(false);
  });

  function submitAndFail(error: unknown): HTMLElement {
    const fixture = TestBed.createComponent(Login);
    fixture.detectChanges();

    fixture.componentInstance.loginForm.setValue({ username: 'admin', password: 'secret' });
    fixture.componentInstance.submit();
    loginResponse$.error(error);
    fixture.detectChanges();

    return fixture.nativeElement as HTMLElement;
  }

  it('should show the API detail when login fails with a ProblemDetail', () => {
    const compiled = submitAndFail(
      new HttpErrorResponse({
        status: 503,
        error: { detail: 'The user service is not available right now.' },
      }),
    );

    expect(compiled.querySelector('.alert-danger')?.textContent?.trim()).toBe(
      'The user service is not available right now.',
    );
  });

  it('should show a connection message when the server cannot be reached', () => {
    const compiled = submitAndFail(new HttpErrorResponse({ status: 0, error: null }));

    expect(compiled.querySelector('.alert-danger')?.textContent).toContain(
      'Unable to connect to the server.',
    );
  });

  it('should show the login fallback when the error has no detail', () => {
    const compiled = submitAndFail(new HttpErrorResponse({ status: 500 }));

    expect(compiled.querySelector('.alert-danger')?.textContent?.trim()).toBe(
      'Login failed. Please try again.',
    );
  });

  it('should redirect an ADMIN to Users after sign-in', async () => {
    const fixture = TestBed.createComponent(Login);
    fixture.detectChanges();

    fixture.componentInstance.loginForm.setValue({ username: 'admin', password: 'secret' });
    fixture.componentInstance.submit();
    loginResponse$.next({ id: 'user-1', username: 'admin', role: 'ADMIN' });
    loginResponse$.complete();
    await fixture.whenStable();

    expect(TestBed.inject(Router).url).toBe('/users');
    expect(logoutCalls).toBe(0);
    expect(fixture.componentInstance.errorMessage()).toBeNull();
  });

  it('should redirect a TRAVEL_MANAGER to Travels after sign-in', async () => {
    const fixture = TestBed.createComponent(Login);
    fixture.detectChanges();

    fixture.componentInstance.loginForm.setValue({ username: 'manager', password: 'secret' });
    fixture.componentInstance.submit();
    loginResponse$.next({ id: 'manager-1', username: 'manager', role: 'TRAVEL_MANAGER' });
    loginResponse$.complete();

    await fixture.whenStable();

    expect(fixture.componentInstance.loading()).toBe(false);
    expect(TestBed.inject(Router).url).toBe('/travels');
    expect(logoutCalls).toBe(0);
  });

  it('should redirect a TRAVELER to Browse after sign-in', async () => {
    const fixture = TestBed.createComponent(Login);
    fixture.detectChanges();

    fixture.componentInstance.loginForm.setValue({ username: 'alice', password: 'secret' });
    fixture.componentInstance.submit();
    loginResponse$.next({ id: 'traveler-1', username: 'alice', role: 'TRAVELER' });
    loginResponse$.complete();
    await fixture.whenStable();

    expect(fixture.componentInstance.loading()).toBe(false);
    expect(TestBed.inject(Router).url).toBe('/browse');
    expect(logoutCalls).toBe(0);
  });

  it('should clear loading after successful login', () => {
    const fixture = TestBed.createComponent(Login);
    fixture.detectChanges();

    fixture.componentInstance.loginForm.setValue({
      username: 'admin',
      password: 'secret',
    });

    fixture.componentInstance.submit();
    loginResponse$.next({ id: 'user-1', username: 'admin', role: 'ADMIN' });
    loginResponse$.complete();

    expect(fixture.componentInstance.loading()).toBe(false);
  });
});
