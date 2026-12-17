import { Route } from '@angular/router';

import { routes } from './app.routes';
import { roleGuard } from './core/auth/guards/auth.guard';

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

  it.each(['users', 'travelers', 'travels', 'payment-methods'])(
    'should open /%s to ADMIN only',
    (path) => {
      expect(child(path)?.data?.['roles']).toEqual(['ADMIN']);
    },
  );

  it('should send the empty path to users and unknown paths to the shell', () => {
    expect(child('')?.redirectTo).toBe('users');
    expect(routes.find((route) => route.path === '**')?.redirectTo).toBe('');
  });
});
