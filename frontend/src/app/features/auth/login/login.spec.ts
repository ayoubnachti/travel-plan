import { HttpErrorResponse } from '@angular/common/http';
import { provideHttpClient } from '@angular/common/http';
import { provideRouter } from '@angular/router';
import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';

import { AuthService } from '../../../core/auth/auth.service';
import { Login } from './login';

describe('Login', () => {
  let loginCalls: unknown[];
  let loginResponse$: Subject<unknown>;

  const authServiceMock = {
    login: (credentials: unknown) => {
      loginCalls.push(credentials);
      return loginResponse$.asObservable();
    },
  };

  beforeEach(async () => {
    loginCalls = [];
    loginResponse$ = new Subject<unknown>();

    await TestBed.configureTestingModule({
      imports: [Login],
      providers: [
        provideHttpClient(),
        provideRouter([{ path: 'users', component: Login }]),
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
