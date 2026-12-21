import { HttpErrorResponse } from '@angular/common/http';
import { provideHttpClient } from '@angular/common/http';
import { Router, provideRouter } from '@angular/router';
import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';

import { AuthService } from '../../../core/auth/auth.service';
import { Register } from './register';

describe('Register', () => {
  let registerCalls: unknown[];
  let registerResponse$: Subject<unknown>;

  const authServiceMock = {
    register: (credentials: unknown) => {
      registerCalls.push(credentials);
      return registerResponse$.asObservable();
    },
  };

  beforeEach(async () => {
    registerCalls = [];
    registerResponse$ = new Subject<unknown>();

    await TestBed.configureTestingModule({
      imports: [Register],
      providers: [
        provideHttpClient(),
        provideRouter([
          { path: 'browse', component: Register },
          { path: 'login', component: Register },
          { path: 'register', component: Register },
        ]),
        { provide: AuthService, useValue: authServiceMock },
      ],
    }).compileComponents();
  });

  it('should render registration fields and a login link', () => {
    const fixture = TestBed.createComponent(Register);
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('#username')).toBeTruthy();
    expect(compiled.querySelector('#email')).toBeTruthy();
    expect(compiled.querySelector('#fullName')).toBeTruthy();
    expect(compiled.querySelector('#password')).toBeTruthy();
    expect(compiled.querySelector('a[href="/login"]')?.textContent).toContain('Sign in');
  });

  it('should show validation errors and not submit an invalid form', () => {
    const fixture = TestBed.createComponent(Register);
    fixture.detectChanges();

    fixture.componentInstance.submit();
    fixture.detectChanges();

    expect(registerCalls).toHaveLength(0);
    expect(fixture.nativeElement.textContent).toContain(
      'Username must be 3–50 characters using letters, numbers, ".", "_" or "-".',
    );
    expect(fixture.nativeElement.textContent).toContain(
      'Password must be 12–72 characters and no more than 72 UTF-8 bytes.',
    );
  });

  it('should submit valid fields and redirect to the traveler homepage', async () => {
    const fixture = TestBed.createComponent(Register);
    fixture.detectChanges();
    const request = {
      username: 'salma',
      email: 'salma@example.com',
      fullName: 'Salma Idrissi',
      password: 'a-valid-password',
    };

    fixture.componentInstance.registerForm.setValue(request);
    fixture.componentInstance.submit();
    expect(registerCalls).toEqual([request]);

    registerResponse$.next({ id: 'user-2', username: 'salma', role: 'TRAVELER' });
    registerResponse$.complete();
    await fixture.whenStable();

    expect(TestBed.inject(Router).url).toBe('/browse');
  });

  it('should display the backend ProblemDetail for an HTTP 409', () => {
    const fixture = TestBed.createComponent(Register);
    fixture.detectChanges();
    fixture.componentInstance.registerForm.setValue({
      username: 'salma',
      email: 'salma@example.com',
      fullName: 'Salma Idrissi',
      password: 'a-valid-password',
    });
    fixture.componentInstance.submit();
    registerResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: {
          type: 'about:blank',
          title: 'Conflict',
          status: 409,
          detail: 'Username already exists.',
        },
      }),
    );
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('[role="alert"]')?.textContent?.trim()).toBe(
      'Username already exists.',
    );
  });

  it('should display backend validation details', () => {
    const fixture = TestBed.createComponent(Register);
    fixture.detectChanges();
    fixture.componentInstance.registerForm.setValue({
      username: 'salma',
      email: 'salma@example.com',
      fullName: 'Salma Idrissi',
      password: 'a-valid-password',
    });
    fixture.componentInstance.submit();
    registerResponse$.error(
      new HttpErrorResponse({
        status: 400,
        error: { detail: 'Password must be at least 12 characters.' },
      }),
    );
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('[role="alert"]')?.textContent?.trim()).toBe(
      'Password must be at least 12 characters.',
    );
  });
});
