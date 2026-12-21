import { Route } from '@angular/router';

import { routes } from './app.routes';
import { roleGuard, roleHomeGuard } from './core/auth/guards/auth.guard';

describe('app routes', () => {
  const shell = routes.find((route) => route.path === '') as Route;
  const child = (path: string) => shell.children?.find((route) => route.path === path);

  it('should keep the login page outside the guarded shell', () => {
    const login = routes.find((route) => route.path === 'login');

    expect(login?.canActivate).toBeUndefined();
    expect(login?.canActivateChild).toBeUndefined();
  });

  it('should guard every shell child with the role guard', () => {
    expect(shell.canActivateChild).toEqual([roleGuard]);
  });

  it.each(['users', 'travelers', 'payment-methods'])('should open /%s to ADMIN only', (path) => {
    expect(child(path)?.data?.['roles']).toEqual(['ADMIN']);
  });

  it('should allow ADMIN and TRAVEL_MANAGER to manage travels', () => {
    expect(child('travels')?.data?.['roles']).toEqual(['TRAVEL_MANAGER', 'ADMIN']);
  });

  it('should allow every role to browse and view travel details', () => {
    expect(child('browse')?.data?.['roles']).toEqual(['TRAVELER', 'TRAVEL_MANAGER', 'ADMIN']);
    expect(child('browse/:id')?.data?.['roles']).toEqual(['TRAVELER', 'TRAVEL_MANAGER', 'ADMIN']);
  });

  it('should send the empty path through the role homepage guard and unknown paths to root', () => {
    expect(child('')?.canActivate).toEqual([roleHomeGuard]);
    expect(child('')?.redirectTo).toBeUndefined();
    expect(routes.find((route) => route.path === '**')?.redirectTo).toBe('');
  });
});
