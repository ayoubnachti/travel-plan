import { Routes } from '@angular/router';

import { roleGuard, roleHomeGuard } from './core/auth/guards/auth.guard';
import { ADMIN_DASHBOARD_ROLES, ALL_ROLES, TRAVEL_MANAGEMENT_ROLES } from './core/auth/roles';
import { Login } from './features/auth/login/login';
import { TravelBrowsePage } from './features/travels/travel-browse-page';
import { TravelDetailPage } from './features/travels/travel-detail-page';
import { UsersPage } from './features/users/users-page';
import { TravelersPage } from './features/travelers/travelers-page';
import { TravelsPage } from './features/travels/travels-page';
import { PaymentMethodsPage } from './features/payment-methods/payment-methods-page';
import { AppShell } from './layout/app-shell';
import { ComingSoonPage } from './shared/coming-soon-page';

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
        path: 'travels',
        component: TravelsPage,
        data: { roles: TRAVEL_MANAGEMENT_ROLES },
      },
      {
        path: 'browse',
        component: TravelBrowsePage,
        data: { roles: ALL_ROLES },
      },
      {
        path: 'browse/:id',
        component: TravelDetailPage,
        data: { roles: ALL_ROLES },
      },
      {
        path: 'managers/:id',
        component: ComingSoonPage,
        data: { roles: ALL_ROLES },
      },
      {
        path: 'payment-methods',
        component: PaymentMethodsPage,
        data: { roles: ADMIN_DASHBOARD_ROLES },
      },
      {
        path: '',
        pathMatch: 'full',
        canActivate: [roleHomeGuard],
        component: ComingSoonPage,
      },
    ],
  },
  {
    path: '**',
    redirectTo: '',
  },
];
