import { Route } from '@angular/router';

import { routes } from './app.routes';
import { ComingSoonPage } from './features/coming-soon/coming-soon-page';
import { TravelersPage } from './features/travelers/travelers-page';
import { TravelsPage } from './features/travels/travels-page';
import { guestGuard, homeGuard, roleGuard, roleMatchGuard } from './core/auth/guards/auth.guard';

describe('app routes', () => {
  const shell = routes.find((route) => route.path === '' && route.children) as Route;
  const child = (path: string) => shell.children?.find((route) => route.path === path);
  const children = (path: string) => shell.children?.filter((route) => route.path === path) ?? [];

  it.each(['login', 'register'])('should keep /%s public and redirect signed-in users', (path) => {
    const page = routes.find((route) => route.path === path);

    expect(page?.canActivate).toEqual([guestGuard]);
  });

  it('should map the root path through the role homepage guard', () => {
    const root = routes.find((route) => route.path === '' && route.pathMatch === 'full');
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
    ['privacy', ['TRAVELER']],
  ] as const)('should protect /%s with its minimum role', (path, roles) => {
    expect(child(path)?.data?.['roles']).toEqual(roles);
  });

  it.each(['travels', 'travelers'])(
    'should keep the functional /%s page for admins and use a coming-soon page for managers',
    (path) => {
      const matchingRoutes = children(path);

      expect(matchingRoutes.map((route) => route.data?.['roles'])).toEqual([
        ['ADMIN'],
        ['TRAVEL_MANAGER'],
      ]);
      expect(matchingRoutes.every((route) => route.canMatch?.includes(roleMatchGuard))).toBe(true);
      expect(matchingRoutes.map((route) => route.component)).toEqual(
        path === 'travels' ? [TravelsPage, ComingSoonPage] : [TravelersPage, ComingSoonPage],
      );
    },
  );

  it('should send unknown paths to the role-aware root route', () => {
    expect(routes.find((route) => route.path === '**')?.redirectTo).toBe('/');
  });
});
