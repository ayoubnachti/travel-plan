import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Subject } from 'rxjs';

import { AuthService } from '../core/auth/auth.service';
import { AppShell } from './app-shell';

@Component({ template: 'login page' })
class LoginStub {}

describe('AppShell', () => {
  let fixture: ComponentFixture<AppShell>;
  let logoutCalls: number;
  let logoutResponse$: Subject<void>;

  const authServiceMock = {
    logout: () => {
      logoutCalls++;
      return logoutResponse$.asObservable();
    },
  };

  function logoutButton(): HTMLButtonElement {
    const button = Array.from(
      (fixture.nativeElement as HTMLElement).querySelectorAll<HTMLButtonElement>('nav button'),
    ).find((candidate) => candidate.textContent?.includes('Log'));
    if (!button) {
      throw new Error('Logout button not rendered');
    }
    return button;
  }

  beforeEach(async () => {
    logoutCalls = 0;
    logoutResponse$ = new Subject<void>();

    await TestBed.configureTestingModule({
      imports: [AppShell],
      providers: [
        provideRouter([{ path: 'login', component: LoginStub }]),
        { provide: AuthService, useValue: authServiceMock },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(AppShell);
    fixture.detectChanges();
  });

  it('should render the navigation links and the page outlet', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    const links = Array.from(compiled.querySelectorAll('a.nav-link')).map((link) =>
      link.getAttribute('href'),
    );

    expect(links).toEqual(['/users', '/travelers']);
    expect(compiled.querySelector('main router-outlet')).toBeTruthy();
    expect(logoutButton().textContent?.trim()).toBe('Log out');
  });

  it('should log out through AuthService and then go to login', async () => {
    logoutButton().click();
    fixture.detectChanges();

    // Waits for the backend logout before leaving the page.
    expect(logoutCalls).toBe(1);
    expect(logoutButton().disabled).toBe(true);
    expect(logoutButton().textContent?.trim()).toBe('Logging out...');
    expect(TestBed.inject(Router).url).toBe('/');

    logoutResponse$.next();
    logoutResponse$.complete();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(TestBed.inject(Router).url).toBe('/login');
    expect(fixture.componentInstance.loggingOut()).toBe(false);
  });

  it('should ignore a second click while logging out', () => {
    logoutButton().click();
    fixture.componentInstance.logout();

    expect(logoutCalls).toBe(1);
  });
});
