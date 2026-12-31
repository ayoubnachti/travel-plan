// @vitest-environment jsdom

import { afterEach, describe, expect, it } from 'vitest';

import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Route, Router, RouterOutlet, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { of, throwError } from 'rxjs';

import { AuthService } from './core/auth/auth.service';
import { CurrentUser } from './core/auth/auth.models';
import { guestGuard, homeGuard, roleGuard } from './core/auth/guards/auth.guard';
import { ADMIN_DASHBOARD_ROLES, ALL_ROLES, TRAVEL_MANAGEMENT_ROLES } from './core/auth/roles';
import { routes } from './app.routes';
import { ComingSoonPage } from './features/coming-soon/coming-soon-page';
import { MyTripsPage } from './features/my-trips/my-trips-page';
import { TravelersPage } from './features/travelers/travelers-page';
import { TravelsPage } from './features/travels/travels-page';
import { TravelBrowsePage } from './features/travels/travel-browse-page';
import { TravelDetailPage } from './features/travels/travel-detail-page';
import { PaymentMethodsPage } from './features/payment-methods/payment-methods-page';
import { UsersPage } from './features/users/users-page';
import { DashboardPage } from './features/dashboard/dashboard-page';
import {
  FeedbackListPage,
  ManagerPage,
  ReportsPage,
  TravelerProfilePage,
} from './features/feedback/feedback-pages';
import { Login } from './features/auth/login/login';
import { Register } from './features/auth/register/register';
import { AppShell } from './layout/app-shell';

@Component({
  standalone: true,
  template: '<router-outlet />',
  imports: [RouterOutlet],
})
class TestShell {}

@Component({
  standalone: true,
  template: '',
})
class TestPage {}

describe('app routes', () => {
  const shell = routes.find((route) => route.path === '' && route.children) as Route;

  const child = (path: string) => shell.children?.find((route) => route.path === path);

  const children = (path: string) => shell.children?.filter((route) => route.path === path) ?? [];

  // Lazy routes have no `component`: resolve `loadComponent` to see which page they serve.
  async function lazyPage(route: Route | undefined): Promise<unknown> {
    expect(route?.component).toBeUndefined();
    expect(route?.loadComponent).toBeTypeOf('function');
    return route?.loadComponent?.();
  }

  it.each(['login', 'register'])('should keep /%s public and redirect signed-in users', (path) => {
    const page = routes.find((route) => route.path === path);
    expect(page?.canActivate).toEqual([guestGuard]);
  });

  it('should load /login and /register eagerly', () => {
    expect(routes.find((route) => route.path === 'login')?.component).toBe(Login);
    expect(routes.find((route) => route.path === 'register')?.component).toBe(Register);
  });

  it('should load the shell lazily for the root path and the guarded pages', async () => {
    const root = routes.find((route) => route.path === '' && route.pathMatch === 'full');

    await expect(lazyPage(root)).resolves.toBe(AppShell);
    await expect(lazyPage(shell)).resolves.toBe(AppShell);
  });

  it('should keep /privacy public and outside the guarded shell', async () => {
    const privacy = routes.find((route) => route.path === 'privacy');

    await expect(lazyPage(privacy)).resolves.toBe(ComingSoonPage);
    expect(privacy?.canActivate).toBeUndefined();
    expect(shell.children?.some((route) => route.path === 'privacy')).toBe(false);
  });

  it('should map the root path through the role homepage guard', () => {
    const root = routes.find((route) => route.path === '' && route.pathMatch === 'full');
    expect(root?.canActivate).toEqual([homeGuard]);
  });

  it('should guard every shell child with the role guard', () => {
    expect(shell.canActivateChild).toEqual([roleGuard]);
  });

  it.each(['users', 'payment-methods'])('should restrict /%s to admins', (path) => {
    expect(child(path)?.data?.['roles']).toEqual(ADMIN_DASHBOARD_ROLES);
  });

  it('should allow managers and admins to manage travels using the functional page', async () => {
    expect(child('travels')?.data?.['roles']).toEqual(TRAVEL_MANAGEMENT_ROLES);
    await expect(lazyPage(child('travels'))).resolves.toBe(TravelsPage);
    expect(children('travels')).toHaveLength(1);
  });

  it('should allow every role to browse and view travel details', async () => {
    expect(child('browse')?.data?.['roles']).toEqual(ALL_ROLES);
    await expect(lazyPage(child('browse'))).resolves.toBe(TravelBrowsePage);
    expect(child('browse/:id')?.data?.['roles']).toEqual(ALL_ROLES);
    await expect(lazyPage(child('browse/:id'))).resolves.toBe(TravelDetailPage);
  });

  it.each([
    ['my-trips', ['TRAVELER']],
    ['profile', ALL_ROLES],
    ['managers/:id', ALL_ROLES],
    ['dashboard', ['TRAVEL_MANAGER']],
    ['travelers/:id', ['TRAVEL_MANAGER']],
    ['feedback', ['TRAVEL_MANAGER']],
    ['reports', ['ADMIN']],
  ] as const)('should protect /%s with its configured roles', (path, roles) => {
    expect(child(path)?.data?.['roles']).toEqual(roles);
  });

  it('should load /dashboard lazily with the dashboard page', async () => {
    await expect(lazyPage(child('dashboard'))).resolves.toBe(DashboardPage);
  });

  it('should serve /my-trips with the My trips page', async () => {
    await expect(lazyPage(child('my-trips'))).resolves.toBe(MyTripsPage);
  });

  it.each([
    ['profile', TravelerProfilePage, ALL_ROLES],
    ['travelers/:id', TravelerProfilePage, ['TRAVEL_MANAGER']],
    ['managers/:id', ManagerPage, ALL_ROLES],
    ['feedback', FeedbackListPage, ['TRAVEL_MANAGER']],
    ['reports', ReportsPage, ['ADMIN']],
  ] as const)('should serve /%s lazily with its feedback page', async (path, page, roles) => {
    expect(child(path)?.data?.['roles']).toEqual(roles);
    await expect(lazyPage(child(path))).resolves.toBe(page);
  });

  it('should serve /travelers with one subscribers page for managers and admins', async () => {
    expect(children('travelers')).toHaveLength(1);
    await expect(lazyPage(child('travelers'))).resolves.toBe(TravelersPage);
    expect(child('travelers')?.data?.['roles']).toEqual(TRAVEL_MANAGEMENT_ROLES);
    expect(child('travelers')?.canMatch).toBeUndefined();
  });

  it('should use the functional admin pages for user and payment management', async () => {
    await expect(lazyPage(child('users'))).resolves.toBe(UsersPage);
    await expect(lazyPage(child('payment-methods'))).resolves.toBe(PaymentMethodsPage);
  });

  it('should send unknown paths to the role-aware root route', () => {
    expect(routes.find((route) => route.path === '**')?.redirectTo).toBe('/');
  });
});

describe('role-based route redirects', () => {
  function replaceComponent(route: Route): Route {
    if (route.redirectTo !== undefined) {
      return { ...route };
    }

    // A route can't have both component and loadComponent.
    const eager: Route = { ...route };
    delete eager.loadComponent;
    return {
      ...eager,
      component: route.children ? TestShell : TestPage,
      ...(route.children ? { children: route.children.map(replaceComponent) } : {}),
    };
  }

  async function navigateWithUser(url: string, user: CurrentUser | null): Promise<string> {
    const authService = {
      isAuthenticated: () => user !== null,
      getAccessToken: () => (user ? 'test-token' : null),
      refresh: () =>
        user
          ? of({
              accessToken: 'test-token',
              tokenType: 'Bearer',
              expiresIn: 900,
            })
          : throwError(() => new Error('Not authenticated')),
      getCurrentUser: () => (user ? of(user) : throwError(() => new Error('Not authenticated'))),
      clearSession: () => undefined,
    } as unknown as AuthService;

    const testRoutes = routes.map((route) => replaceComponent(route));

    TestBed.configureTestingModule({
      providers: [provideRouter(testRoutes), { provide: AuthService, useValue: authService }],
    });

    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);

    return TestBed.inject(Router).url;
  }

  afterEach(() => {
    TestBed.resetTestingModule();
  });

  it('should redirect a traveler from /travels to /browse', async () => {
    const traveler = {
      id: 'user-1',
      username: 'traveler',
      role: 'TRAVELER',
    } as CurrentUser;

    await expect(navigateWithUser('/travels', traveler)).resolves.toBe('/browse');
  });

  it.each([
    ['TRAVEL_MANAGER', '/travelers'],
    ['ADMIN', '/travelers'],
    ['TRAVELER', '/browse'],
  ] as const)('should send a %s who opens /travelers to %s', async (role, expected) => {
    const user = { id: 'user-1', username: 'someone', role } as CurrentUser;

    await expect(navigateWithUser('/travelers', user)).resolves.toBe(expected);
  });

  it.each([
    ['TRAVELER', '/browse'],
    ['TRAVEL_MANAGER', '/dashboard'],
    ['ADMIN', '/dashboard'],
  ] as const)('should land a %s on %s', async (role, expected) => {
    const user = { id: 'user-1', username: 'someone', role } as CurrentUser;

    await expect(navigateWithUser('/', user)).resolves.toBe(expected);
  });

  it.each([
    ['TRAVEL_MANAGER', '/dashboard'],
    ['ADMIN', '/dashboard'],
    ['TRAVELER', '/browse'],
  ] as const)('should send a %s who opens /dashboard to %s', async (role, expected) => {
    const user = { id: 'user-1', username: 'someone', role } as CurrentUser;

    await expect(navigateWithUser('/dashboard', user)).resolves.toBe(expected);
  });

  it.each([
    ['TRAVEL_MANAGER', '/dashboard'],
    ['ADMIN', '/dashboard'],
    ['TRAVELER', '/browse'],
  ] as const)('should send a %s who opens /managers/me to %s', async (role, expected) => {
    const user = { id: 'user-1', username: 'someone', role } as CurrentUser;

    await expect(navigateWithUser('/managers/me', user)).resolves.toBe(expected);
  });

  it('should keep /managers/:id for a real manager id', async () => {
    const user = { id: 'user-1', username: 'someone', role: 'TRAVELER' } as CurrentUser;
    const url = '/managers/5c6339ee-9107-4864-a346-cb34a0d1f325';

    await expect(navigateWithUser(url, user)).resolves.toBe(url);
  });

  it('should redirect a logged-out user from /browse to /login', async () => {
    await expect(navigateWithUser('/browse', null)).resolves.toBe('/login');
  });
});
