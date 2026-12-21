import { Routes } from '@angular/router';

import { guestGuard, homeGuard, roleGuard, roleMatchGuard } from './core/auth/guards/auth.guard';
import { Login } from './features/auth/login/login';
import { Register } from './features/auth/register/register';
import { ComingSoonPage } from './features/coming-soon/coming-soon-page';
import { UsersPage } from './features/users/users-page';
import { TravelersPage } from './features/travelers/travelers-page';
import { TravelsPage } from './features/travels/travels-page';
import { PaymentMethodsPage } from './features/payment-methods/payment-methods-page';
import { AppShell } from './layout/app-shell';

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
    path: '',
    component: AppShell,
    canActivateChild: [roleGuard],
    children: [
      {
        path: 'users',
        component: UsersPage,
        data: { roles: ['ADMIN'] },
      },
      {
        path: 'travelers',
        component: TravelersPage,
        canMatch: [roleMatchGuard],
        data: { roles: ['ADMIN'] },
      },
      {
        path: 'travelers/:id',
        component: ComingSoonPage,
        data: { title: 'Traveler profile', roles: ['TRAVEL_MANAGER'] },
      },
      {
        path: 'travels',
        component: TravelsPage,
        canMatch: [roleMatchGuard],
        data: { roles: ['ADMIN'] },
      },
      {
        path: 'travels',
        component: ComingSoonPage,
        canMatch: [roleMatchGuard],
        data: { title: 'Manage travels', roles: ['TRAVEL_MANAGER'] },
      },
      {
        path: 'travelers',
        component: ComingSoonPage,
        canMatch: [roleMatchGuard],
        data: { title: 'Subscribers', roles: ['TRAVEL_MANAGER'] },
      },
      {
        path: 'payment-methods',
        component: PaymentMethodsPage,
        data: { roles: ['ADMIN'] },
      },
      {
        path: 'browse',
        component: ComingSoonPage,
        data: { title: 'Browse and search', roles: ['TRAVELER'] },
      },
      {
        path: 'browse/:id',
        component: ComingSoonPage,
        data: { title: 'Travel details', roles: ['TRAVELER'] },
      },
      {
        path: 'my-trips',
        component: ComingSoonPage,
        data: { title: 'My trips', roles: ['TRAVELER'] },
      },
      {
        path: 'profile',
        component: ComingSoonPage,
        data: { title: 'My profile', roles: ['TRAVELER'] },
      },
      {
        path: 'managers/:id',
        component: ComingSoonPage,
        data: { title: 'Manager page', roles: ['TRAVELER'] },
      },
      {
        path: 'dashboard',
        component: ComingSoonPage,
        data: { title: 'Dashboard', roles: ['TRAVEL_MANAGER'] },
      },
      {
        path: 'feedback',
        component: ComingSoonPage,
        data: { title: 'Feedback', roles: ['TRAVEL_MANAGER'] },
      },
      {
        path: 'reports',
        component: ComingSoonPage,
        data: { title: 'Reports', roles: ['ADMIN'] },
      },
      {
        path: 'privacy',
        component: ComingSoonPage,
        data: { title: 'Privacy notice', roles: ['TRAVELER'] },
      },
    ],
  },
  {
    path: '**',
    redirectTo: '/',
  },
];
