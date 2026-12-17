import { Routes } from '@angular/router';

import { authGuard } from './core/auth/guards/auth.guard';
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
    canActivateChild: [authGuard],
    children: [
      {
        path: 'users',
        component: UsersPage,
      },
      {
        path: 'travelers',
        component: TravelersPage,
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
