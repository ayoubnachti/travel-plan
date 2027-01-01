import { Route, Routes } from '@angular/router';

import { guestGuard, homeGuard, roleGuard } from './core/auth/guards/auth.guard';
import { ADMIN_DASHBOARD_ROLES, ALL_ROLES, TRAVEL_MANAGEMENT_ROLES } from './core/auth/roles';

// Login and register stay eager: they are the first page most visitors see. Every other page is
// lazy, so the initial bundle only carries the theme, the shell's dependencies and the sign-in
// pages (TP-129).
import { Login } from './features/auth/login/login';
import { Register } from './features/auth/register/register';

const appShell = () => import('./layout/app-shell').then((shell) => shell.AppShell);
const feedbackPages = () => import('./features/feedback/feedback-pages');

function roleRoute(
  path: string,
  loadComponent: NonNullable<Route['loadComponent']>,
  roles: readonly string[],
): Route {
  return {
    path,
    loadComponent,
    data: { roles },
  };
}

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    canActivate: [homeGuard],
    loadComponent: appShell,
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
    loadComponent: () =>
      import('./features/coming-soon/coming-soon-page').then((page) => page.ComingSoonPage),
    data: { title: 'Privacy notice' },
  },
  {
    path: '',
    loadComponent: appShell,
    canActivateChild: [roleGuard],
    children: [
      roleRoute(
        'users',
        () => import('./features/users/users-page').then((page) => page.UsersPage),
        ADMIN_DASHBOARD_ROLES,
      ),

      roleRoute(
        'travelers',
        () => import('./features/travelers/travelers-page').then((page) => page.TravelersPage),
        TRAVEL_MANAGEMENT_ROLES,
      ),
      roleRoute('travelers/:id', () => feedbackPages().then((pages) => pages.TravelerProfilePage), [
        'TRAVEL_MANAGER',
      ]),

      roleRoute(
        'travels',
        () => import('./features/travels/travels-page').then((page) => page.TravelsPage),
        TRAVEL_MANAGEMENT_ROLES,
      ),

      roleRoute(
        'browse',
        () => import('./features/travels/travel-browse-page').then((page) => page.TravelBrowsePage),
        ALL_ROLES,
      ),
      roleRoute(
        'browse/:id',
        () => import('./features/travels/travel-detail-page').then((page) => page.TravelDetailPage),
        ALL_ROLES,
      ),

      roleRoute(
        'my-trips',
        () => import('./features/my-trips/my-trips-page').then((page) => page.MyTripsPage),
        ['TRAVELER'],
      ),
      roleRoute(
        'profile',
        () => feedbackPages().then((pages) => pages.TravelerProfilePage),
        ALL_ROLES,
      ),
      // Before managers/:id: "me" is not a manager id. Managers and the admin get their dashboard,
      // a traveler is then sent home by the guard (TP-108).
      { path: 'managers/me', pathMatch: 'full', redirectTo: '/dashboard' },
      roleRoute(
        'managers/:id',
        () => feedbackPages().then((pages) => pages.ManagerPage),
        ALL_ROLES,
      ),
      roleRoute(
        'dashboard',
        () => import('./features/dashboard/dashboard-page').then((page) => page.DashboardPage),
        ['TRAVEL_MANAGER'],
      ),
      roleRoute('feedback', () => feedbackPages().then((pages) => pages.FeedbackListPage), [
        'TRAVEL_MANAGER',
      ]),
      roleRoute(
        'payment-methods',
        () =>
          import('./features/payment-methods/payment-methods-page').then(
            (page) => page.PaymentMethodsPage,
          ),
        ADMIN_DASHBOARD_ROLES,
      ),
      roleRoute('reports', () => feedbackPages().then((pages) => pages.ReportsPage), ['ADMIN']),
    ],
  },
  {
    path: '**',
    redirectTo: '/',
  },
];
