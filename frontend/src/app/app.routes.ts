import { Route, Routes } from '@angular/router';

import { guestGuard, homeGuard, roleGuard } from './core/auth/guards/auth.guard';
import { ADMIN_DASHBOARD_ROLES, ALL_ROLES, TRAVEL_MANAGEMENT_ROLES } from './core/auth/roles';

import { Login } from './features/auth/login/login';
import { Register } from './features/auth/register/register';
import { ComingSoonPage } from './features/coming-soon/coming-soon-page';
import { MyTripsPage } from './features/my-trips/my-trips-page';
import { UsersPage } from './features/users/users-page';
import { TravelersPage } from './features/travelers/travelers-page';
import { TravelsPage } from './features/travels/travels-page';
import { TravelBrowsePage } from './features/travels/travel-browse-page';
import { TravelDetailPage } from './features/travels/travel-detail-page';
import { PaymentMethodsPage } from './features/payment-methods/payment-methods-page';
import { AppShell } from './layout/app-shell';
import {
  FeedbackListPage,
  ManagerPage,
  ReportsPage,
  TravelerProfilePage,
} from './features/feedback/feedback-pages';

function roleRoute(
  path: string,
  component: NonNullable<Route['component']>,
  roles: readonly string[],
): Route {
  return {
    path,
    component,
    data: { roles },
  };
}

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    canActivate: [homeGuard],
    component: AppShell,
  },
  {
    path: 'login',
    component: Login,
    canActivate: [guestGuard],
  },
  {
    path: 'register',
    component: Register,
    canActivate: [guestGuard],
  },
  {
    path: 'privacy',
    component: ComingSoonPage,
    data: { title: 'Privacy notice' },
  },
  {
    path: '',
    component: AppShell,
    canActivateChild: [roleGuard],
    children: [
      roleRoute('users', UsersPage, ADMIN_DASHBOARD_ROLES),

      roleRoute('travelers', TravelersPage, TRAVEL_MANAGEMENT_ROLES),
      roleRoute('travelers/:id', TravelerProfilePage, ['TRAVEL_MANAGER']),

      roleRoute('travels', TravelsPage, TRAVEL_MANAGEMENT_ROLES),

      roleRoute('browse', TravelBrowsePage, ALL_ROLES),
      roleRoute('browse/:id', TravelDetailPage, ALL_ROLES),

      roleRoute('my-trips', MyTripsPage, ['TRAVELER']),
      roleRoute('profile', TravelerProfilePage, ALL_ROLES),
      // Before managers/:id: "me" is not a manager id. Managers and the admin get their dashboard,
      // a traveler is then sent home by the guard (TP-108).
      { path: 'managers/me', pathMatch: 'full', redirectTo: '/dashboard' },
      roleRoute('managers/:id', ManagerPage, ALL_ROLES),
      {
        // Lazy: the initial bundle is already over its budget (TP-108).
        path: 'dashboard',
        loadComponent: () =>
          import('./features/dashboard/dashboard-page').then((page) => page.DashboardPage),
        data: { roles: ['TRAVEL_MANAGER'] },
      },
      roleRoute('feedback', FeedbackListPage, ['TRAVEL_MANAGER']),
      roleRoute('payment-methods', PaymentMethodsPage, ADMIN_DASHBOARD_ROLES),
      roleRoute('reports', ReportsPage, ['ADMIN']),
    ],
  },
  {
    path: '**',
    redirectTo: '/',
  },
];
