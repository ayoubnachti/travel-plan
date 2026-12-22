import { Route, Routes } from '@angular/router';

import { guestGuard, homeGuard, roleGuard, roleMatchGuard } from './core/auth/guards/auth.guard';
import { Login } from './features/auth/login/login';
import { Register } from './features/auth/register/register';
import { ComingSoonPage } from './features/coming-soon/coming-soon-page';
import { MyTripsPage } from './features/my-trips/my-trips-page';
import { UsersPage } from './features/users/users-page';
import { TravelersPage } from './features/travelers/travelers-page';
import { TravelsPage } from './features/travels/travels-page';
import { PaymentMethodsPage } from './features/payment-methods/payment-methods-page';
import { AppShell } from './layout/app-shell';

function roleRoute(
  path: string,
  component: NonNullable<Route['component']>,
  roles: string[],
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
  roles: string[],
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
      roleRoute('users', UsersPage, ['ADMIN']),
      {
        ...roleRoute('travelers', TravelersPage, ['ADMIN']),
        canMatch: [roleMatchGuard],
      },
      comingSoonRoute('travelers/:id', 'Traveler profile', ['TRAVEL_MANAGER']),
      {
        ...roleRoute('travels', TravelsPage, ['ADMIN']),
        canMatch: [roleMatchGuard],
      },
      comingSoonRoute('travels', 'Manage travels', ['TRAVEL_MANAGER'], [roleMatchGuard]),
      comingSoonRoute('travelers', 'Subscribers', ['TRAVEL_MANAGER'], [roleMatchGuard]),
      roleRoute('payment-methods', PaymentMethodsPage, ['ADMIN']),
      comingSoonRoute('browse', 'Browse and search', ['TRAVELER']),
      comingSoonRoute('browse/:id', 'Travel details', ['TRAVELER']),
      roleRoute('my-trips', MyTripsPage, ['TRAVELER']),
      comingSoonRoute('profile', 'My profile', ['TRAVELER']),
      comingSoonRoute('managers/:id', 'Manager page', ['TRAVELER']),
      comingSoonRoute('dashboard', 'Dashboard', ['TRAVEL_MANAGER']),
      comingSoonRoute('feedback', 'Feedback', ['TRAVEL_MANAGER']),
      comingSoonRoute('reports', 'Reports', ['ADMIN']),
    ],
  },
  {
    path: '**',
    redirectTo: '/',
  },
];
