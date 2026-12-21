// @vitest-environment jsdom

import {
  afterEach,
  beforeAll,
  describe,
  expect,
  it,
} from 'vitest';

import { Component, Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import {
  BrowserTestingModule,
  platformBrowserTesting,
} from '@angular/platform-browser/testing';

import {
  Route,
  provideRouter,
  Router,
} from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { of, throwError } from 'rxjs';

import { routes } from './app.routes';
import { AuthService } from './core/auth/auth.service';
import { CurrentUser } from './core/auth/auth.models';
import {
  guestGuard,
  homeGuard,
  roleGuard,
  roleMatchGuard,
} from './core/auth/guards/auth.guard';
import { ComingSoonPage } from './features/coming-soon/coming-soon-page';
import { TravelersPage } from './features/travelers/travelers-page';
import { TravelsPage } from './features/travels/travels-page';

// Lightweight components avoid loading external HTML/SCSS templates.
@Component({
  standalone: true,
  template: '<router-outlet />',
  imports: [],
})
class TestShell { }

@Component({
  standalone: true,
  template: '',
})
class TestPage { }

beforeAll(() => {
  TestBed.initTestEnvironment(
    BrowserTestingModule,
    platformBrowserTesting(),
  );
});

describe('app routes', () => {
  const shell = routes.find(
    (route) => route.path === '' && route.children,
  ) as Route;

  const child = (path: string) =>
    shell.children?.find((route) => route.path === path);

  const children = (path: string) =>
    shell.children?.filter((route) => route.path === path) ?? [];

  it.each(['login', 'register'])(
    'should keep /%s public and redirect signed-in users',
    (path) => {
      const page = routes.find((route) => route.path === path);

      expect(page?.canActivate).toEqual([guestGuard]);
    },
  );

  it('should keep /privacy public and outside the guarded shell', () => {
    const privacy = routes.find((route) => route.path === 'privacy');

    expect(privacy?.component).toBe(ComingSoonPage);
    expect(privacy?.canActivate).toBeUndefined();
    expect(shell.children?.some((route) => route.path === 'privacy')).toBe(false);
  });

  it('should map the root path through the role homepage guard', () => {
    const root = routes.find(
      (route) => route.path === '' && route.pathMatch === 'full',
    );

    expect(root?.canActivate).toEqual([homeGuard]);
  });

  it('should guard every shell child with the role guard', () => {
    expect(shell.canActivateChild).toEqual([roleGuard]);
  });

  it.each([
    ['browse', ['TRAVELER']],
    ['browse/:id', ['TRAVELER']],
    ['my-trips', ['TRAVELER']],
    ['profile', ['TRAVELER']],
    ['managers/:id', ['TRAVELER']],
    ['dashboard', ['TRAVEL_MANAGER']],
    ['travelers/:id', ['TRAVEL_MANAGER']],
    ['feedback', ['TRAVEL_MANAGER']],
    ['reports', ['ADMIN']],
    ['users', ['ADMIN']],
    ['payment-methods', ['ADMIN']],
  ] as const)(
    'should protect /%s with its minimum role',
    (path, roles) => {
      expect(child(path)?.data?.['roles']).toEqual(roles);
    },
  );

  it.each(['travels', 'travelers'])(
    'should keep the functional /%s page for admins and use a coming-soon page for managers',
    (path) => {
      const matchingRoutes = children(path);

      expect(
        matchingRoutes.map((route) => route.data?.['roles']),
      ).toEqual([
        ['ADMIN'],
        ['TRAVEL_MANAGER'],
      ]);

      expect(
        matchingRoutes.every((route) =>
          route.canMatch?.includes(roleMatchGuard),
        ),
      ).toBe(true);

      expect(
        matchingRoutes.map((route) => route.component),
      ).toEqual(
        path === 'travels'
          ? [TravelsPage, ComingSoonPage]
          : [TravelersPage, ComingSoonPage],
      );
    },
  );

  it('should send unknown paths to the role-aware root route', () => {
    expect(
      routes.find((route) => route.path === '**')?.redirectTo,
    ).toBe('/');
  });
});

describe('role-based route redirects', () => {
  function replaceComponent(route: Route): Route {
    // Redirect routes must remain unchanged.
    if (route.redirectTo !== undefined) {
      return { ...route };
    }

    return {
      ...route,
      component: route.children ? TestShell : TestPage,
      ...(route.children
        ? {
          children: route.children.map(replaceComponent),
        }
        : {}),
    };
  }

  async function navigateWithUser(
    url: string,
    user: CurrentUser | null,
  ): Promise<string> {
    const authService = {
      isAuthenticated: () => user !== null,

      getAccessToken: () =>
        user ? 'test-token' : null,

      refresh: () =>
        user
          ? of({
            accessToken: 'test-token',
            tokenType: 'Bearer',
            expiresIn: 900,
          })
          : throwError(() => new Error('Not authenticated')),

      getCurrentUser: () =>
        user
          ? of(user)
          : throwError(() => new Error('Not authenticated')),

      clearSession: () => undefined,
    } as unknown as AuthService;

    // Preserve the real guards and route configuration,
    // replacing only components that would load external templates.
    const testRoutes = routes.map((route) => {
      const replaced = replaceComponent(route);

      if (route.path === '' && route.children) {
        return {
          ...replaced,
          component: TestShell,
        };
      }

      return replaced;
    });

    TestBed.configureTestingModule({
      providers: [
        provideRouter(testRoutes),
        {
          provide: AuthService,
          useValue: authService,
        },
      ],
    });

    const harness = await RouterTestingHarness.create();

    await harness.navigateByUrl(url);

    return TestBed.inject(Router).url;
  }

  afterEach(() => {
    TestBed.resetTestingModule();
  });

  it('should redirect an authenticated TRAVELER from /travels to /browse', async () => {
    const traveler = {
      id: 'user-1',
      username: 'traveler',
      role: 'TRAVELER',
    } as CurrentUser;

    await expect(
      navigateWithUser('/travels', traveler),
    ).resolves.toBe('/browse');
  });

  it('should redirect a logged-out user from /browse to /login', async () => {
    await expect(
      navigateWithUser('/browse', null),
    ).resolves.toBe('/login');
  });
});
