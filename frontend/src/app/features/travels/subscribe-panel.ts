import { Component, InjectionToken, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import {
  EMPTY,
  Observable,
  Subject,
  catchError,
  concatMap,
  distinctUntilChanged,
  forkJoin,
  map,
  of,
  startWith,
  switchMap,
} from 'rxjs';

import { CurrentUser } from '../../core/auth/auth.models';
import { AuthService } from '../../core/auth/auth.service';
import { Booking, MyTrip, PlacesLeft } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { CONFIRMING_MESSAGE, subscribeAndConfirm } from '../../core/bookings/confirm-booking';
import {
  FINISH_NO_ANSWER_MESSAGE,
  STILL_PENDING_MESSAGE,
  noAnswer,
  notBooked,
} from '../../core/bookings/subscribe-result';
import { subscriptionsOpen } from '../../core/bookings/subscription-window';
import { problemMessage } from '../../core/http/problem-message';
import { Travel } from '../../core/travels/travel.models';
import { PayPanel } from './pay-panel';

/** The current time. Tests replace it to fix "today". */
export const SUBSCRIBE_PANEL_NOW = new InjectionToken<() => Date>('SUBSCRIBE_PANEL_NOW', {
  providedIn: 'root',
  factory: () => () => new Date(),
});

/** What the panel shows under the places line: the first case of the brief's table that is true. */
export type SubscribeStatus =
  'loading' | 'error' | 'manager' | 'pending' | 'subscribed' | 'closed' | 'full' | 'open';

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

/**
 * `load` shows the loading text. `refresh` reloads the places and `/me` in place, so the pay
 * panel and the message stay. `places` reloads only the places.
 */
type Action = 'load' | 'refresh' | 'places' | 'subscribe' | 'finish';

function attempt<T>(source: Observable<T>): Observable<Attempt<T>> {
  return source.pipe(
    map((value): Attempt<T> => ({ ok: true, value })),
    catchError((error: unknown) => of<Attempt<T>>({ ok: false, error })),
  );
}

@Component({
  selector: 'app-subscribe-panel',
  imports: [PayPanel, RouterLink],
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
  /** Shown above the status. It lives here, so a reload can't take it away with the pay panel. */
  readonly subscribeError = signal('');
  /** My `PENDING` booking on this travel: the place is kept, the payment is not finished. */
  readonly pendingBooking = signal<Booking | null>(null);
  /** A pay panel attempt is open: nothing may remove the panel until it ends. */
  readonly paying = signal(false);
  readonly finishing = signal(false);
  /** Finish payment got `PENDING`: the same request is sent again by itself. */
  readonly confirming = signal(false);
  readonly confirmingMessage = CONFIRMING_MESSAGE;

  readonly status = computed<SubscribeStatus>(() => {
    const travel = this.travel();
    const places = this.places();

    if (this.paying()) {
      return 'open';
    }
    if (this.loading()) {
      return 'loading';
    }
    if (this.loadError()) {
      return 'error';
    }
    if (this.user()?.id === travel.managerId) {
      return 'manager';
    }
    if (this.pendingBooking()) {
      return 'pending';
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
            switchMap((action) => this.run(action, travelId)),
          );
        }),
        takeUntilDestroyed(),
      )
      .subscribe();
  }

  retry(): void {
    if (!this.paying()) {
      this.actions.next('load');
    }
  }

  /** Reloads the places and `/me` without the loading text: the pay panel stays. */
  refresh(): void {
    this.actions.next('refresh');
  }

  /** Free travels only: a paid one goes through the pay panel. */
  subscribe(): void {
    if (this.subscribing() || this.status() !== 'open' || this.travel().price > 0) {
      return;
    }
    this.subscribing.set(true);
    this.actions.next('subscribe');
  }

  /** Sends `POST /api/bookings` again with the `PENDING` booking's own `paymentId`. */
  finishPayment(): void {
    if (this.finishing() || this.status() !== 'pending' || !this.pendingBooking()?.paymentId) {
      return;
    }
    this.finishing.set(true);
    this.subscribeError.set('');
    this.actions.next('finish');
  }

  onAttempt(open: boolean): void {
    this.paying.set(open);
    if (open) {
      this.subscribeError.set('');
    }
  }

  /** The pay panel subscribed: `CONFIRMED`, or `PENDING` when the payment's result is not known. */
  onBooked(booking: Booking): void {
    this.paying.set(false);
    this.applyBooking(booking);
    this.actions.next('places');
  }

  /** 402, 404 or 409 from the pay panel: keep its message here, then reload in place. */
  onPayFailed(message: string): void {
    this.paying.set(false);
    this.subscribeError.set(message);
    this.refresh();
  }

  private run(action: Action, travelId: string): Observable<void> {
    switch (action) {
      case 'load':
        return this.loadAll(travelId);
      case 'refresh':
        return this.refreshAll(travelId);
      case 'places':
        return this.reloadPlaces(travelId);
      case 'subscribe':
        return this.runSubscribe(travelId);
      case 'finish':
        return this.runFinish(travelId);
    }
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
    this.pendingBooking.set(null);
    this.paying.set(false);
    this.finishing.set(false);
    this.confirming.set(false);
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

  /** `/me` and the places again, in place. A failed `/me` keeps what the panel showed. */
  private refreshAll(travelId: string): Observable<void> {
    return forkJoin({
      trips: attempt(this.bookingsService.myTrips()),
      places: attempt(this.bookingsService.places(travelId)),
    }).pipe(
      map(({ trips, places }) => {
        this.applyTrips(travelId, trips);
        this.applyPlaces(places);
      }),
    );
  }

  private reloadPlaces(travelId: string): Observable<void> {
    return attempt(this.bookingsService.places(travelId)).pipe(
      map((places) => this.applyPlaces(places)),
    );
  }

  private runSubscribe(travelId: string): Observable<void> {
    this.subscribeError.set('');

    return this.bookingsService.subscribe(travelId).pipe(
      switchMap(() => {
        this.subscribed.set(true);
        this.subscribing.set(false);
        return this.reloadPlaces(travelId);
      }),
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
            const meWins = noAnswer(error) && this.subscribed();
            this.subscribeError.set(
              meWins ? '' : problemMessage(error, 'Unable to subscribe to this travel.'),
            );
            this.subscribing.set(false);
          }),
        ),
      ),
    );
  }

  private runFinish(travelId: string): Observable<void> {
    const paymentId = this.pendingBooking()?.paymentId ?? '';

    return subscribeAndConfirm(() => this.bookingsService.subscribe(travelId, paymentId)).pipe(
      concatMap(({ booking, final }) => {
        // PENDING: the same request goes again by itself; Finish payment stays off meanwhile.
        this.confirming.set(!final);
        if (!final) {
          return EMPTY;
        }
        this.finishing.set(false);
        if (booking.status === 'PENDING') {
          this.subscribeError.set(STILL_PENDING_MESSAGE);
          return of(undefined);
        }
        this.applyBooking(booking);
        return this.reloadPlaces(travelId);
      }),
      catchError((error: unknown) => {
        this.confirming.set(false);
        if (!notBooked(error)) {
          // No answer, or another error: nothing has changed.
          this.subscribeError.set(problemMessage(error, FINISH_NO_ANSWER_MESSAGE));
          this.finishing.set(false);
          return of(undefined);
        }
        // The booking is gone: keep why, then show what the API has now.
        this.subscribeError.set(problemMessage(error, 'This payment can no longer be finished.'));
        return this.refreshAll(travelId).pipe(map(() => this.finishing.set(false)));
      }),
    );
  }

  private applyBooking(booking: Booking): void {
    this.subscribed.set(booking.status !== 'CANCELLED');
    this.pendingBooking.set(booking.status === 'PENDING' ? booking : null);
  }

  private applyTrips(travelId: string, trips: Attempt<MyTrip[]>): void {
    if (trips.ok) {
      // A cancelled booking does not count: the user can subscribe again.
      const active = trips.value.find(
        (trip) => trip.travelId === travelId && trip.status !== 'CANCELLED',
      );
      this.subscribed.set(!!active);
      this.pendingBooking.set(active?.status === 'PENDING' ? active : null);
    }
  }

  private applyPlaces(places: Attempt<PlacesLeft>): void {
    this.places.set(places.ok ? places.value : null);
    this.placesFailed.set(!places.ok);
  }
}
