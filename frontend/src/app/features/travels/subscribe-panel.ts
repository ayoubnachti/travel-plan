import { HttpErrorResponse } from '@angular/common/http';
import { Component, InjectionToken, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import {
  Observable,
  Subject,
  catchError,
  distinctUntilChanged,
  forkJoin,
  map,
  of,
  startWith,
  switchMap,
} from 'rxjs';

import { CurrentUser } from '../../core/auth/auth.models';
import { AuthService } from '../../core/auth/auth.service';
import { MyTrip, PlacesLeft } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { subscriptionsOpen } from '../../core/bookings/subscription-window';
import { problemMessage } from '../../core/http/problem-message';
import { Travel } from '../../core/travels/travel.models';

/** The current time. Tests replace it to fix "today". */
export const SUBSCRIBE_PANEL_NOW = new InjectionToken<() => Date>('SUBSCRIBE_PANEL_NOW', {
  providedIn: 'root',
  factory: () => () => new Date(),
});

/** What the panel shows under the places line: the first case of the brief's table that is true. */
export type SubscribeStatus =
  'loading' | 'error' | 'manager' | 'subscribed' | 'closed' | 'full' | 'open';

type Attempt<T> = { ok: true; value: T } | { ok: false; error: unknown };

/** The error of the first failed attempt, in the order given, or `null` when none failed. */
function firstError(...results: Attempt<unknown>[]): { error: unknown } | null {
  for (const result of results) {
    if (!result.ok) {
      return { error: result.error };
    }
  }
  return null;
}

type Action = 'load' | 'subscribe';

function attempt<T>(source: Observable<T>): Observable<Attempt<T>> {
  return source.pipe(
    map((value): Attempt<T> => ({ ok: true, value })),
    catchError((error: unknown) => of<Attempt<T>>({ ok: false, error })),
  );
}

/** After these the booking may exist anyway, so what `/me` says wins over the error. */
function bookingMayExist(error: unknown): boolean {
  return error instanceof HttpErrorResponse && [0, 503, 504].includes(error.status);
}

@Component({
  selector: 'app-subscribe-panel',
  imports: [RouterLink],
  templateUrl: './subscribe-panel.html',
})
export class SubscribePanel {
  private readonly authService = inject(AuthService);
  private readonly bookingsService = inject(BookingsService);
  private readonly now = inject(SUBSCRIBE_PANEL_NOW);
  private readonly actions = new Subject<Action>();

  readonly travel = input.required<Travel>();

  readonly loading = signal(true);
  readonly loadError = signal('');
  readonly user = signal<CurrentUser | null>(null);
  readonly subscribed = signal(false);
  readonly places = signal<PlacesLeft | null>(null);
  readonly placesFailed = signal(false);
  readonly subscribing = signal(false);
  readonly subscribeError = signal('');

  readonly status = computed<SubscribeStatus>(() => {
    const travel = this.travel();
    const places = this.places();

    if (this.loading()) {
      return 'loading';
    }
    if (this.loadError()) {
      return 'error';
    }
    if (this.user()?.id === travel.managerId) {
      return 'manager';
    }
    if (this.subscribed()) {
      return 'subscribed';
    }
    // Covers a travel that has started: its days left are below 0.
    if (!subscriptionsOpen(travel.startDate, this.now())) {
      return 'closed';
    }
    if (places && places.placesLeft <= 0) {
      return 'full';
    }
    return 'open';
  });

  constructor() {
    toObservable(this.travel)
      .pipe(
        map((travel) => travel.id),
        distinctUntilChanged(),
        // A new travel drops every answer still on its way for the previous one.
        switchMap((travelId) => {
          this.reset();
          return this.actions.pipe(
            startWith<Action>('load'),
            switchMap((action) =>
              action === 'load' ? this.loadAll(travelId) : this.runSubscribe(travelId),
            ),
          );
        }),
        takeUntilDestroyed(),
      )
      .subscribe();
  }

  retry(): void {
    this.actions.next('load');
  }

  subscribe(): void {
    if (this.subscribing() || this.status() !== 'open') {
      return;
    }
    this.subscribing.set(true);
    this.actions.next('subscribe');
  }

  private reset(): void {
    this.loading.set(true);
    this.loadError.set('');
    this.user.set(null);
    this.subscribed.set(false);
    this.places.set(null);
    this.placesFailed.set(false);
    this.subscribing.set(false);
    this.subscribeError.set('');
  }

  /** The loading text stays until the current user, `/me` and the places have all answered or failed. */
  private loadAll(travelId: string): Observable<void> {
    this.loading.set(true);
    this.loadError.set('');

    return forkJoin({
      user: attempt(this.authService.getCurrentUser()),
      trips: attempt(this.bookingsService.myTrips()),
      places: attempt(this.bookingsService.places(travelId)),
    }).pipe(
      map(({ user, trips, places }) => {
        if (user.ok) {
          this.user.set(user.value);
        }
        const failed = firstError(user, trips);
        this.loadError.set(
          failed ? problemMessage(failed.error, 'Unable to load your subscription.') : '',
        );
        this.applyTrips(travelId, trips);
        this.applyPlaces(places);
        this.loading.set(false);
      }),
    );
  }

  private runSubscribe(travelId: string): Observable<void> {
    this.subscribeError.set('');

    return this.bookingsService.subscribe(travelId).pipe(
      switchMap(() => {
        this.subscribed.set(true);
        this.subscribing.set(false);
        return attempt(this.bookingsService.places(travelId));
      }),
      map((places) => this.applyPlaces(places)),
      catchError((error: unknown) =>
        // The view and the disabled button stay as they are until `/me` and the places answer,
        // then everything changes at once: no status text flashes in between.
        forkJoin({
          trips: attempt(this.bookingsService.myTrips()),
          places: attempt(this.bookingsService.places(travelId)),
        }).pipe(
          map(({ trips, places }) => {
            this.loadError.set(
              trips.ok ? '' : problemMessage(trips.error, 'Unable to load your subscription.'),
            );
            this.applyTrips(travelId, trips);
            this.applyPlaces(places);
            const meWins = bookingMayExist(error) && this.subscribed();
            this.subscribeError.set(
              meWins ? '' : problemMessage(error, 'Unable to subscribe to this travel.'),
            );
            this.subscribing.set(false);
          }),
        ),
      ),
    );
  }

  private applyTrips(travelId: string, trips: Attempt<MyTrip[]>): void {
    if (trips.ok) {
      // A cancelled booking does not count: the user can subscribe again.
      this.subscribed.set(
        trips.value.some((trip) => trip.travelId === travelId && trip.status !== 'CANCELLED'),
      );
    }
  }

  private applyPlaces(places: Attempt<PlacesLeft>): void {
    this.places.set(places.ok ? places.value : null);
    this.placesFailed.set(!places.ok);
  }
}
