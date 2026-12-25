import { Route, Routes } from '@angular/router';

import { guestGuard, homeGuard, roleGuard, roleMatchGuard } from './core/auth/guards/auth.guard';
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

function comingSoonRoute(
  path: string,
  title: string,
  roles: readonly string[],
  canMatch?: Route['canMatch'],
): Route {
  return {
    path,
    component: ComingSoonPage,
    ...(canMatch ? { canMatch } : {}),
    data: { title, roles },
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

      {
        ...roleRoute('travelers', TravelersPage, ADMIN_DASHBOARD_ROLES),
        canMatch: [roleMatchGuard],
      },
      comingSoonRoute('travelers/:id', 'Traveler profile', ['TRAVEL_MANAGER']),

      roleRoute('travels', TravelsPage, TRAVEL_MANAGEMENT_ROLES),

      comingSoonRoute('travelers', 'Subscribers', ['TRAVEL_MANAGER'], [roleMatchGuard]),

      roleRoute('browse', TravelBrowsePage, ALL_ROLES),
      roleRoute('browse/:id', TravelDetailPage, ALL_ROLES),

      roleRoute('my-trips', MyTripsPage, ['TRAVELER']),
      comingSoonRoute('profile', 'My profile', ['TRAVELER']),
      comingSoonRoute('managers/:id', 'Manager page', ALL_ROLES),
      comingSoonRoute('dashboard', 'Dashboard', ['TRAVEL_MANAGER']),
      comingSoonRoute('feedback', 'Feedback', ['TRAVEL_MANAGER']),
      roleRoute('payment-methods', PaymentMethodsPage, ADMIN_DASHBOARD_ROLES),
      comingSoonRoute('reports', 'Reports', ['ADMIN']),
    ],
  },
  {
    path: '**',
    redirectTo: '/',
  },
];
