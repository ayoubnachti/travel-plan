import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { NEVER } from 'rxjs';

import { AuthService } from '../../core/auth/auth.service';
import { Role } from '../../core/auth/roles';
import { StatsService } from '../../core/stats/stats.service';
import { DashboardPage } from './dashboard-page';

describe('DashboardPage', () => {
  function render(role: Role): HTMLElement {
    TestBed.configureTestingModule({
      imports: [DashboardPage],
      providers: [
        provideRouter([]),
        {
          provide: AuthService,
          useValue: { getCurrentUserSnapshot: () => ({ id: 'user-1', username: 'u', role }) },
        },
        {
          provide: StatsService,
          useValue: { managerDashboard: () => NEVER, adminDashboard: () => NEVER },
        },
      ],
    });
    const fixture = TestBed.createComponent(DashboardPage);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('shows the admin dashboard to the admin', () => {
    const page = render('ADMIN');

    expect(page.querySelector('app-admin-dashboard')).not.toBeNull();
    expect(page.querySelector('app-manager-dashboard')).toBeNull();
  });

  it('shows the manager dashboard to a manager', () => {
    const page = render('TRAVEL_MANAGER');

    expect(page.querySelector('app-manager-dashboard')).not.toBeNull();
    expect(page.querySelector('app-admin-dashboard')).toBeNull();
  });
});
