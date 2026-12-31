import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, forkJoin, map, of } from 'rxjs';

import { UsersService } from '../users/users.service';
import { AdminDashboard, ManagerDashboard } from './stats.models';

/** GET /api/users/names takes at most 50 ids (UserController). */
export const NAMES_BATCH_SIZE = 50;

@Injectable({ providedIn: 'root' })
export class StatsService {
  private readonly http = inject(HttpClient);
  private readonly users = inject(UsersService);

  /** The caller's own dashboard: a manager, or the admin. */
  managerDashboard(): Observable<ManagerDashboard> {
    return this.http.get<ManagerDashboard>('/api/stats/managers/me');
  }

  adminDashboard(): Observable<AdminDashboard> {
    return this.http.get<AdminDashboard>('/api/stats/admin');
  }

  /**
   * Full names by id, asked 50 ids at a time. Duplicates are asked once. Fails if one batch
   * fails: the caller shows the page without names.
   */
  names(ids: readonly string[]): Observable<Map<string, string>> {
    const unique = [...new Set(ids)];
    if (!unique.length) {
      return of(new Map());
    }
    const batches: string[][] = [];
    for (let start = 0; start < unique.length; start += NAMES_BATCH_SIZE) {
      batches.push(unique.slice(start, start + NAMES_BATCH_SIZE));
    }
    return forkJoin(batches.map((batch) => this.users.findNames(batch))).pipe(
      map((answers) => new Map(answers.flat().map((user) => [user.id, user.fullName]))),
    );
  }
}
