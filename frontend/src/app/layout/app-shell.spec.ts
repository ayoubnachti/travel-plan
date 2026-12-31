import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { NgbConfig } from '@ng-bootstrap/ng-bootstrap/config';
import { NgbOffcanvas } from '@ng-bootstrap/ng-bootstrap/offcanvas';
import { Subject } from 'rxjs';

import { AuthService } from '../core/auth/auth.service';
import { Role } from '../core/auth/roles';
import { AppShell } from './app-shell';

@Component({ template: 'page' })
class PageStub {}

describe('AppShell', () => {
  let fixture: ComponentFixture<AppShell>;
  let logoutCalls: number;
  let logoutResponse$: Subject<void>;
  let activeRole: Role;

  const authServiceMock = {
    getCurrentUserSnapshot: () => ({
      id: 'user-1',
      username: 'test',
      role: activeRole,
    }),
    logout: () => {
      logoutCalls++;
      return logoutResponse$.asObservable();
    },
  };

  function shell(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function createForRole(role: Role): ComponentFixture<AppShell> {
    activeRole = role;
    const roleFixture = TestBed.createComponent(AppShell);
    roleFixture.detectChanges();
    return roleFixture;
  }

  function logoutButton(): HTMLButtonElement {
    const button = Array.from(shell().querySelectorAll<HTMLButtonElement>('nav button')).find(
      (candidate) => candidate.textContent?.includes('Log'),
    );
    if (!button) {
      throw new Error('Logout button not rendered');
    }
    return button;
  }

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
    activeRole = 'ADMIN';

    await TestBed.configureTestingModule({
      imports: [AppShell],
      providers: [
        provideRouter([
          { path: 'login', component: PageStub },
          { path: 'register', component: PageStub },
          { path: 'users', component: PageStub },
          { path: 'travelers', component: PageStub },
          { path: 'travels', component: PageStub },
          { path: 'payment-methods', component: PageStub },
          { path: 'browse', component: PageStub },
          { path: 'my-trips', component: PageStub },
          { path: 'profile', component: PageStub },
          { path: 'dashboard', component: PageStub },
          { path: 'feedback', component: PageStub },
          { path: 'reports', component: PageStub },
          { path: '**', component: PageStub },
        ]),
        { provide: AuthService, useValue: authServiceMock },
      ],
    }).compileComponents();

    TestBed.inject(NgbConfig).animation = false;
    fixture = createForRole('ADMIN');
  });

  afterEach(() => {
    TestBed.inject(NgbOffcanvas).dismiss();
  });

  it.each([
    ['TRAVELER', ['/browse', '/my-trips', '/profile']],
    [
      'TRAVEL_MANAGER',
      ['/dashboard', '/travels', '/travelers', '/feedback', '/browse', '/my-trips', '/profile'],
    ],
    [
      'ADMIN',
      [
        '/dashboard',
        '/travels',
        '/travelers',
        '/feedback',
        '/reports',
        '/users',
        '/payment-methods',
        '/browse',
        '/my-trips',
        '/profile',
      ],
    ],
  ] as const)('should display only the %s navigation links', (role, expected) => {
    const roleFixture = createForRole(role);
    const links = Array.from(
      (roleFixture.nativeElement as HTMLElement).querySelectorAll('.navbar-nav .nav-link'),
    ).map((link) => link.getAttribute('href'));

    expect(links).toEqual(expected);
    roleFixture.destroy();
  });

  it.each([
    ['TRAVELER', '/browse'],
    ['TRAVEL_MANAGER', '/dashboard'],
    ['ADMIN', '/dashboard'],
  ] as const)('should link the %s logo to its homepage', async (role, homepage) => {
    const roleFixture = createForRole(role);
    const logo = (roleFixture.nativeElement as HTMLElement).querySelector<HTMLAnchorElement>(
      '.navbar-brand',
    )!;

    expect(logo.getAttribute('href')).toBe(homepage);
    logo.click();
    await roleFixture.whenStable();

    expect(TestBed.inject(Router).url).toBe(homepage);
    roleFixture.destroy();
  });

  it('should render desktop links, an accessible hamburger and the page outlet', () => {
    const links = Array.from(shell().querySelectorAll('.navbar-nav .nav-link')).map((link) =>
      link.getAttribute('href'),
    );

    expect(links).toEqual([
      '/dashboard',
      '/travels',
      '/travelers',
      '/feedback',
      '/reports',
      '/users',
      '/payment-methods',
      '/browse',
      '/my-trips',
      '/profile',
    ]);
    expect(shell().querySelector('nav.navbar')?.classList).toContain('navbar-expand-lg');
    expect(shell().querySelector('.navbar-toggler')?.getAttribute('aria-label')).toBe(
      'Open navigation menu',
    );
    expect(shell().querySelector('.navbar-toggler')?.getAttribute('aria-expanded')).toBe('false');
    expect(shell().querySelector('main router-outlet')).toBeTruthy();
  });

  it('should open the mobile drawer and close it with the close button', async () => {
    const panel = await openDrawer();

    expect(shell().querySelector('.navbar-toggler')?.getAttribute('aria-expanded')).toBe('true');
    expect(panel).toBeTruthy();
    expect(panel.classList).toContain('offcanvas-start');
    expect(panel.getAttribute('aria-labelledby')).toBe('menu-drawer-title');
    expect(
      Array.from(panel.querySelectorAll('a.nav-link')).map((link) => link.textContent?.trim()),
    ).toEqual([
      'Dashboard',
      'Travels',
      'Subscribers',
      'Feedback',
      'Reports',
      'Users',
      'Payment methods',
      'Browse',
      'My trips',
      'My profile',
    ]);

    panel.querySelector<HTMLButtonElement>('.btn-close')!.click();
    await settle();

    expect(drawer()).toBeNull();
    expect(shell().querySelector('.navbar-toggler')?.getAttribute('aria-expanded')).toBe('false');
  });

  it('should close the mobile drawer and navigate after selecting a link', async () => {
    const panel = await openDrawer();
    const travelers = Array.from(panel.querySelectorAll<HTMLAnchorElement>('a.nav-link')).find(
      (link) => link.textContent?.trim() === 'Subscribers',
    )!;

    travelers.click();
    await settle();

    expect(drawer()).toBeNull();
    expect(TestBed.inject(Router).url).toBe('/travelers');
  });

  it('should close the drawer and log out from the mobile menu', async () => {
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

  it('should wait for logout before navigating to login', async () => {
    logoutButton().click();
    fixture.detectChanges();

    expect(logoutCalls).toBe(1);
    expect(logoutButton().disabled).toBe(true);
    expect(logoutButton().textContent?.trim()).toBe('Logging out...');

    logoutResponse$.next();
    logoutResponse$.complete();
    await settle();

    expect(TestBed.inject(Router).url).toBe('/login');
    expect(fixture.componentInstance.loggingOut()).toBe(false);
  });

  it('should ignore a second click while logging out', () => {
    logoutButton().click();
    fixture.componentInstance.logout();

    expect(logoutCalls).toBe(1);
  });

  it('should make "Skip to content" the first focusable element and move focus to the page', () => {
    const skip = shell().querySelector<HTMLAnchorElement>('a, button')!;
    const main = shell().querySelector<HTMLElement>('main')!;

    expect(skip.textContent?.trim()).toBe('Skip to content');
    expect(skip.getAttribute('href')).toBe('#main-content');
    expect(main.id).toBe('main-content');

    const click = new MouseEvent('click', { bubbles: true, cancelable: true });
    skip.dispatchEvent(click);

    expect(click.defaultPrevented).toBe(true);
    expect(document.activeElement).toBe(main);
  });

  it.each([
    ['TRAVEL_MANAGER', true],
    ['ADMIN', true],
    ['TRAVELER', false],
  ] as const)('should give a %s the sidebar layout: %s', (role, sidebar) => {
    const roleFixture = createForRole(role);
    const root = roleFixture.nativeElement as HTMLElement;
    const nav = root.querySelector('nav.navbar')!;

    expect(root.classList.contains('app-shell--back-office')).toBe(sidebar);
    expect(nav.classList.contains('app-nav--sidebar')).toBe(sidebar);
    expect(nav.classList.contains('app-nav--topbar')).toBe(!sidebar);
    expect(root.querySelectorAll('nav.navbar')).toHaveLength(1);
    roleFixture.destroy();
  });

  it('should group the admin sidebar links under Manage and My travel', () => {
    const headings = Array.from(shell().querySelectorAll('nav.navbar .app-nav-heading'));
    const lists = Array.from(shell().querySelectorAll('nav.navbar ul.navbar-nav'));

    expect(headings.map((heading) => heading.textContent?.trim())).toEqual(['Manage', 'My travel']);
    expect(lists.map((list) => list.getAttribute('aria-labelledby'))).toEqual(
      headings.map((heading) => heading.id),
    );
    expect(lists[1].querySelectorAll('.nav-link')).toHaveLength(3);
  });

  it('should draw an icon next to every link and the log out button', () => {
    const links = Array.from(shell().querySelectorAll('.navbar-nav .nav-link'));

    links.forEach((link) => expect(link.querySelector('app-nav-icon svg')).toBeTruthy());
    expect(logoutButton().querySelector('app-nav-icon')).toBeTruthy();
  });

  it('should show no group headings to a traveler, in the top bar or the drawer', async () => {
    fixture.destroy();
    fixture = createForRole('TRAVELER');

    expect(shell().querySelector('.app-nav-heading')).toBeNull();
    expect(shell().querySelector('ul.navbar-nav')?.hasAttribute('aria-labelledby')).toBe(false);

    const panel = await openDrawer();
    expect(panel.querySelector('.app-nav-heading')).toBeNull();
    expect(
      Array.from(panel.querySelectorAll('a.nav-link')).map((link) => link.textContent?.trim()),
    ).toEqual(['Browse', 'My trips', 'My profile']);
  });

  it('should show the same groups in the manager drawer, with ids of their own', async () => {
    const panel = await openDrawer();
    const headings = Array.from(panel.querySelectorAll('.app-nav-heading'));

    expect(headings.map((heading) => heading.textContent?.trim())).toEqual(['Manage', 'My travel']);
    const sidebarIds = Array.from(shell().querySelectorAll('.app-nav-heading')).map((h) => h.id);
    headings.forEach((heading) => expect(sidebarIds).not.toContain(heading.id));
    expect(panel.querySelectorAll('app-nav-icon').length).toBeGreaterThan(10);
  });

  it('should mark the current page link', async () => {
    await TestBed.inject(Router).navigateByUrl('/travels');
    await settle();

    const active = shell().querySelector('.navbar-nav .nav-link.active');
    expect(active?.getAttribute('href')).toBe('/travels');
    expect(active?.getAttribute('aria-current')).toBe('page');
  });

  describe('when the window reaches the lg breakpoint', () => {
    let listeners: ((event: MediaQueryListEvent) => void)[];
    let removed: number;

    beforeEach(() => {
      listeners = [];
      removed = 0;
      window.matchMedia = ((query: string) => ({
        media: query,
        matches: false,
        addEventListener: (_type: string, listener: (event: MediaQueryListEvent) => void) =>
          listeners.push(listener),
        removeEventListener: () => removed++,
      })) as unknown as typeof window.matchMedia;
      fixture.destroy();
      fixture = createForRole('ADMIN');
    });

    afterEach(() => {
      delete (window as Partial<Window>).matchMedia;
    });

    function resize(matches: boolean): void {
      listeners.forEach((listener) => listener({ matches } as MediaQueryListEvent));
    }

    it('should close the open drawer so only the sidebar is left', async () => {
      await openDrawer();
      resize(false);
      await settle();
      expect(drawer()).toBeTruthy();

      resize(true);
      await settle();

      expect(drawer()).toBeNull();
      expect(fixture.componentInstance.menuOpen()).toBe(false);
    });

    it('should stop listening when the shell is destroyed', () => {
      fixture.destroy();

      expect(removed).toBe(1);
    });
  });
});
