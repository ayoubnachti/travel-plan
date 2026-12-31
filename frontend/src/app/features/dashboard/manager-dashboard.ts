import { CurrencyPipe, DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { problemMessage } from '../../core/http/problem-message';
import { ManagerDashboard as ManagerDashboardData } from '../../core/stats/stats.models';
import { StatsService } from '../../core/stats/stats.service';
import { PageHeader } from '../../shared/page-header';
import { StarRating } from '../../shared/star-rating';
import { StatTile } from '../../shared/stat-tile';
import { IncomeBars } from './income-bars';

/** The manager's own dashboard (L10): GET /api/stats/managers/me. */
@Component({
  selector: 'app-manager-dashboard',
  imports: [
    CurrencyPipe,
    DatePipe,
    DecimalPipe,
    IncomeBars,
    PageHeader,
    RouterLink,
    StarRating,
    StatTile,
  ],
  templateUrl: './manager-dashboard.html',
})
export class ManagerDashboard {
  private readonly stats = inject(StatsService);

  readonly data = signal<ManagerDashboardData | null>(null);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly hasIncome = computed(() => (this.data()?.totalIncome ?? 0) > 0);

  constructor() {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.error.set('');
    this.stats.managerDashboard().subscribe({
      next: (data) => {
        this.data.set(data);
        this.loading.set(false);
      },
      error: (error: unknown) => {
        this.error.set(problemMessage(error, 'Unable to load your dashboard.'));
        this.loading.set(false);
      },
    });
  }
}
