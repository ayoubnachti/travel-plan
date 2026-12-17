import { Routes } from '@angular/router';

import { roleGuard } from './core/auth/guards/auth.guard';
import { ADMIN_DASHBOARD_ROLES } from './core/auth/roles';
import { Login } from './features/auth/login/login';
import { UsersPage } from './features/users/users-page';
import { TravelersPage } from './features/travelers/travelers-page';
import { AppShell } from './layout/app-shell';

export const routes: Routes = [
  {
    path: 'login',
    component: Login,
  },
  {
    path: '',
    component: AppShell,
    canActivateChild: [roleGuard],
    children: [
      {
        path: 'users',
        component: UsersPage,
        data: { roles: ADMIN_DASHBOARD_ROLES },
      },
      {
        path: 'travelers',
        component: TravelersPage,
        data: { roles: ADMIN_DASHBOARD_ROLES },
      },
      {
        path: '',
        pathMatch: 'full',
        redirectTo: 'users',
      },
    ],
  },
  {
    path: '**',
    redirectTo: '',
  },
];
