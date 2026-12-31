import { CurrencyPipe, DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { problemMessage } from '../../core/http/problem-message';
import { AdminDashboard as AdminDashboardData } from '../../core/stats/stats.models';
import { StatsService } from '../../core/stats/stats.service';
import { PageHeader } from '../../shared/page-header';
import { StarRating } from '../../shared/star-rating';
import { StatTile } from '../../shared/stat-tile';
import { IncomeBars } from './income-bars';

/** The admin's dashboard (L10): GET /api/stats/admin, names from GET /api/users/names. */
@Component({
  selector: 'app-admin-dashboard',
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
  templateUrl: './admin-dashboard.html',
})
export class AdminDashboard {
  private readonly stats = inject(StatsService);

  readonly data = signal<AdminDashboardData | null>(null);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly names = signal<ReadonlyMap<string, string>>(new Map());
  readonly namesFailed = signal(false);
  readonly hasIncome = computed(() =>
    (this.data()?.monthlyIncome ?? []).some((month) => month.income > 0),
  );

  constructor() {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.error.set('');
    this.stats.adminDashboard().subscribe({
      next: (data) => {
        this.data.set(data);
        this.loading.set(false);
        this.loadNames(data);
      },
      error: (error: unknown) => {
        this.error.set(problemMessage(error, 'Unable to load the dashboard.'));
        this.loading.set(false);
      },
    });
  }

  /** The manager's full name, or a short id when names could not be loaded. */
  managerName(id: string): string {
    return this.names().get(id) ?? `Manager ${id.slice(0, 8)}`;
  }

  private loadNames(data: AdminDashboardData): void {
    const ids = [
      ...data.managers.map((manager) => manager.managerId),
      ...data.topTravels.map((travel) => travel.managerId),
      ...data.recentTravels.map((travel) => travel.managerId),
    ];
    this.namesFailed.set(false);
    this.stats.names(ids).subscribe({
      next: (names) => this.names.set(names),
      error: () => this.namesFailed.set(true),
    });
  }
}
