import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { NgbConfig } from '@ng-bootstrap/ng-bootstrap/config';
import { NgbOffcanvas } from '@ng-bootstrap/ng-bootstrap/offcanvas';
import { Subject } from 'rxjs';

import { AuthService } from '../core/auth/auth.service';
import { AppShell } from './app-shell';

@Component({ template: 'page' })
class PageStub {}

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

  function shell(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  /** The navbar's own Log out button (shown inline from the lg breakpoint up). */
  function logoutButton(): HTMLButtonElement {
    const button = Array.from(shell().querySelectorAll<HTMLButtonElement>('nav button')).find(
      (candidate) => candidate.textContent?.includes('Log'),
    );
    if (!button) {
      throw new Error('Logout button not rendered');
    }
    return button;
  }

  /** NgbOffcanvas appends the drawer to <body>, outside the component. */
  function drawer(): HTMLElement | null {
    return document.body.querySelector('.offcanvas.app-menu-drawer');
  }

  async function openDrawer(): Promise<HTMLElement> {
    shell().querySelector<HTMLButtonElement>('.navbar-toggler')!.click();
    fixture.detectChanges();
    await fixture.whenStable();
    return drawer()!;
  }

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
  }

  beforeEach(async () => {
    logoutCalls = 0;
    logoutResponse$ = new Subject<void>();

    await TestBed.configureTestingModule({
      imports: [AppShell],
      providers: [
        provideRouter([
          { path: 'login', component: PageStub },
          { path: 'users', component: PageStub },
          { path: 'travelers', component: PageStub },
          { path: 'travels', component: PageStub },
          { path: 'payment-methods', component: PageStub },
        ]),
        { provide: AuthService, useValue: authServiceMock },
      ],
    }).compileComponents();

    // No CSS transitions in jsdom: open and close the drawer synchronously.
    TestBed.inject(NgbConfig).animation = false;

    fixture = TestBed.createComponent(AppShell);
    fixture.detectChanges();
  });

  afterEach(() => {
    TestBed.inject(NgbOffcanvas).dismiss();
  });

  it('should render the navigation links and the page outlet', () => {
    const links = Array.from(shell().querySelectorAll('a.nav-link')).map((link) =>
      link.getAttribute('href'),
    );

    expect(links).toEqual(['/users', '/travelers', '/travels', '/payment-methods']);
    expect(shell().querySelector('main router-outlet')).toBeTruthy();
    expect(logoutButton().textContent?.trim()).toBe('Log out');
  });

  it('should keep the inline navbar from lg up and the hamburger below it', () => {
    const nav = shell().querySelector('nav.navbar')!;

    expect(nav.classList).toContain('navbar-expand-lg');
    expect(shell().querySelector('.navbar-toggler .navbar-toggler-icon')).toBeTruthy();
    expect(shell().querySelector('[data-bs-toggle]')).toBeNull();
    expect(drawer()).toBeNull();
  });

  it('should open a drawer from the left with the links and Log out', async () => {
    const panel = await openDrawer();

    expect(panel).toBeTruthy();
    expect(panel.classList).toContain('offcanvas-start');
    expect(panel.getAttribute('aria-labelledby')).toBe('menu-drawer-title');
    expect(
      Array.from(panel.querySelectorAll('a.nav-link')).map((link) => link.textContent?.trim()),
    ).toEqual(['Users', 'Travelers', 'Travels', 'Payment methods']);
    expect(panel.textContent).toContain('Admin Dashboard');
    expect(panel.querySelector('button.btn-outline-dark')?.textContent?.trim()).toBe('Log out');
  });

  it('should close the drawer with the close button', async () => {
    const panel = await openDrawer();

    panel.querySelector<HTMLButtonElement>('.btn-close')!.click();
    await settle();

    expect(drawer()).toBeNull();
  });

  it('should close the drawer and navigate when a link is clicked', async () => {
    const panel = await openDrawer();
    const travelers = Array.from(panel.querySelectorAll<HTMLAnchorElement>('a.nav-link')).find(
      (link) => link.textContent?.trim() === 'Travelers',
    )!;

    travelers.click();
    await settle();

    expect(drawer()).toBeNull();
    expect(TestBed.inject(Router).url).toBe('/travelers');
  });

  it('should close the drawer and log out from it', async () => {
    const panel = await openDrawer();

    panel.querySelector<HTMLButtonElement>('button.btn-outline-dark')!.click();
    await settle();

    expect(drawer()).toBeNull();
    expect(logoutCalls).toBe(1);

    logoutResponse$.next();
    logoutResponse$.complete();
    await settle();

    expect(TestBed.inject(Router).url).toBe('/login');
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
