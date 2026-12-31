import { Component, inject } from '@angular/core';

import { AuthService } from '../../core/auth/auth.service';
import { AdminDashboard } from './admin-dashboard';
import { ManagerDashboard } from './manager-dashboard';

/**
 * /dashboard (L10), loaded lazily: the admin sees the admin dashboard, a manager sees their own.
 * The route only lets managers and the admin in.
 */
@Component({
  selector: 'app-dashboard-page',
  imports: [AdminDashboard, ManagerDashboard],
  styles: `
    :host {
      display: block;
      max-width: 1100px;
      margin: 0 auto;
      padding-block: 0.5rem 1.5rem;
    }
  `,
  template: `
    @if (isAdmin) {
      <app-admin-dashboard />
    } @else {
      <app-manager-dashboard />
    }
  `,
})
export class DashboardPage {
  readonly isAdmin = inject(AuthService).getCurrentUserSnapshot()?.role === 'ADMIN';
}
