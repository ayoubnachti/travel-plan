import { CommonModule } from '@angular/common';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { catchError, filter, map, of, switchMap, tap } from 'rxjs';

import { isHttpStatus } from '../../core/http/http-status';
import { problemMessage } from '../../core/http/problem-message';
import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { UsersService } from '../../core/users/users.service';
import { SubscribePanel } from './subscribe-panel';

type TravelLoadResult = { travel: Travel } | { error: unknown };

@Component({
  selector: 'app-travel-detail-page',
  imports: [CommonModule, RouterLink, SubscribePanel],
  styleUrl: './travel-detail-page.scss',
  templateUrl: './travel-detail-page.html',
})
export class TravelDetailPage {
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly travelsService = inject(TravelsService);
  private readonly usersService = inject(UsersService);

  readonly travel = signal<Travel | null>(null);
  readonly managerName = signal<string | null>(null);
  readonly managerNameError = signal('');
  readonly managerNameResolved = signal(false);
  readonly loading = signal(true);
  readonly errorMessage = signal('');

  constructor() {
    this.route.paramMap
      .pipe(
        map((params) => params.get('id')),
        filter((id): id is string => id !== null),
        tap(() => {
          this.loading.set(true);
          this.errorMessage.set('');
          this.travel.set(null);
          this.managerName.set(null);
          this.managerNameError.set('');
          this.managerNameResolved.set(false);
        }),
        switchMap((id) =>
          this.travelsService.get(id).pipe(
            map((travel): TravelLoadResult => ({ travel })),
            catchError((error: unknown) => of({ error })),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((result) => {
        this.loading.set(false);
        if ('error' in result) {
          this.errorMessage.set(
            isHttpStatus(result.error, 404)
              ? problemMessage(result.error, 'Travel not found.')
              : problemMessage(result.error, 'Unable to load travel details.'),
          );
          return;
        }

        this.travel.set(result.travel);
        this.loadManagerName(result.travel);
      });
  }

  private loadManagerName(travel: Travel): void {
    this.usersService.findNames([travel.managerId]).subscribe({
      next: (users) => {
        if (this.travel()?.id === travel.id) {
          this.managerNameResolved.set(true);
          this.managerName.set(
            users.find((user) => user.id === travel.managerId)?.fullName ?? null,
          );
        }
      },
      error: (error: unknown) => {
        if (this.travel()?.id === travel.id) {
          this.managerNameError.set(problemMessage(error, 'Unable to load the manager name.'));
        }
      },
    });
  }
}
