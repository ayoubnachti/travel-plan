import { DatePipe, NgTemplateOutlet, formatCurrency } from '@angular/common';
import {
  Component,
  DestroyRef,
  InjectionToken,
  LOCALE_ID,
  computed,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';

import { MyTrip, MyTripTravel } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { CONFIRMING_MESSAGE, subscribeAndConfirm } from '../../core/bookings/confirm-booking';
import {
  FINISH_NO_ANSWER_MESSAGE,
  STILL_PENDING_MESSAGE,
  notBooked,
} from '../../core/bookings/subscribe-result';
import { FeedbackService } from '../../core/feedback/feedback.service';
import { AuthService } from '../../core/auth/auth.service';
import { problemMessage } from '../../core/http/problem-message';
import { StarRating } from '../../shared/star-rating';
import { TripDateTile } from './trip-date-tile';

/** The current time. Tests replace it to fix "today". */
export const MY_TRIPS_NOW = new InjectionToken<() => Date>('MY_TRIPS_NOW', {
  providedIn: 'root',
  factory: () => () => new Date(),
});

/** A trip whose travel copy has arrived, so it has dates to sort on. */
type DatedTrip = MyTrip & { travel: MyTripTravel };

function hasTravel(trip: MyTrip): trip is DatedTrip {
  return !!trip.travel;
}

interface SortedTrips {
  upcoming: MyTrip[];
  past: MyTrip[];
  cancelled: MyTrip[];
}

@Component({
  selector: 'app-my-trips-page',
  imports: [DatePipe, NgTemplateOutlet, RouterLink, StarRating, TripDateTile],
  styleUrl: './my-trips-page.scss',
  templateUrl: './my-trips-page.html',
})
export class MyTripsPage {
  private readonly bookingsService = inject(BookingsService);
  private readonly feedbackService = inject(FeedbackService);
  private readonly auth = inject(AuthService);
  private readonly now = inject(MY_TRIPS_NOW);
  private readonly locale = inject(LOCALE_ID);
  private readonly destroyRef = inject(DestroyRef);

  readonly trips = signal<MyTrip[]>([]);
  readonly loading = signal(false);
  readonly loaded = signal(false);
  readonly loadError = signal('');

  readonly confirmingTrip = signal<MyTrip | null>(null);
  readonly cancelling = signal(false);
  readonly cancelError = signal('');
  readonly ratings = signal<Record<string, number>>({});
  readonly comments = signal<Record<string, string>>({});
  readonly rated = signal<Record<string, boolean>>({});
  readonly feedbackError = signal<Record<string, string>>({});
  /** The trip whose payment is being finished. One at a time. */
  readonly finishingId = signal<string | null>(null);
  readonly finishMessage = signal('');
  /** Finish payment got `PENDING`: the same request is sent again by itself. */
  readonly confirming = signal(false);
  readonly confirmingMessage = CONFIRMING_MESSAGE;

  /** Recomputed on every load, so "today" moves forward with a reload. */
  readonly sections = computed<SortedTrips>(() => {
    const today = this.todayUtc();
    const upcoming: DatedTrip[] = [];
    const withoutDetails: MyTrip[] = [];
    const past: DatedTrip[] = [];
    const cancelled: MyTrip[] = [];

    for (const trip of this.trips()) {
      if (trip.status === 'CANCELLED') {
        cancelled.push(trip);
      } else if (!hasTravel(trip)) {
        withoutDetails.push(trip);
      } else if (trip.travel.endDate >= today) {
        upcoming.push(trip);
      } else {
        past.push(trip);
      }
    }

    // ISO dates compare as strings.
    upcoming.sort((a, b) => compare(a.travel.startDate, b.travel.startDate));
    past.sort((a, b) => compare(b.travel.endDate, a.travel.endDate));

    return { upcoming: [...upcoming, ...withoutDetails], past, cancelled };
  });

  constructor() {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.loadError.set('');

    this.bookingsService.myTrips().subscribe({
      next: (trips) => {
        this.trips.set(trips);
        const userId = this.auth.getCurrentUserSnapshot()?.id;
        if (userId) {
          this.feedbackService.traveler(userId).subscribe({
            next: (stats) => {
              const existing: Record<string, boolean> = {};
              const ratings: Record<string, number> = {};
              const comments: Record<string, string> = {};
              for (const item of stats.feedback) {
                existing[item.travelId] = true;
                ratings[item.travelId] = item.rating;
                comments[item.travelId] = item.comment ?? '';
              }
              this.rated.set(existing);
              this.ratings.set(ratings);
              this.comments.set(comments);
            },
          });
        }
        this.loaded.set(true);
        this.loading.set(false);
      },
      error: (error: unknown) => {
        this.loadError.set(problemMessage(error, 'Unable to load your trips.'));
        this.loading.set(false);
      },
    });
  }

  updateRating(travelId: string, value: string): void {
    this.ratings.update((current) => ({
      ...current,
      [travelId]: Number(value),
    }));
  }

  updateComment(travelId: string, value: string): void {
    this.comments.update((current) => ({
      ...current,
      [travelId]: value,
    }));
  }

  rate(trip: MyTrip): void {
    const rating = this.ratings()[trip.travelId] ?? 5;
    this.feedbackService
      .rate(trip.travelId, rating, this.comments()[trip.travelId] ?? '')
      .subscribe({
        next: () => {
          this.ratings.update((value) => ({ ...value, [trip.travelId]: rating }));
          this.rated.update((value) => ({ ...value, [trip.travelId]: true }));
        },
        error: (error: unknown) =>
          this.feedbackError.update((value) => ({
            ...value,
            [trip.travelId]: problemMessage(error, 'Unable to submit feedback.'),
          })),
      });
  }

  /** Why an upcoming trip with details has no Cancel button. */
  closedReason(trip: MyTrip): string {
    // A trip that starts today has not started yet (docs/contracts.md section 4).
    return trip.travel && trip.travel.startDate < this.todayUtc()
      ? 'The trip has started.'
      : 'Cancelling is closed: fewer than 3 days left.';
  }

  /** "Paid €1,290.00 with PayPal", or "Paid €1,290.00, refunded" once cancelled. */
  paidText(trip: MyTrip): string {
    const paid = `Paid ${this.euros(trip.amountPaid)}`;
    if (trip.status === 'CANCELLED') {
      return `${paid}, refunded`;
    }
    if (trip.paidWith === 'PAYPAL') {
      return `${paid} with PayPal`;
    }
    return trip.paidWith === 'CARD' ? `${paid} with card` : paid;
  }

  /** A paid trip is always refunded in full (docs/contracts.md section 4). */
  cancelQuestion(trip: MyTrip): string {
    const question = `Cancel your trip "${trip.travel?.title ?? ''}"?`;
    return trip.amountPaid > 0
      ? `${question} You will get ${this.euros(trip.amountPaid)} back.`
      : question;
  }

  canFinish(trip: MyTrip): boolean {
    return trip.status === 'PENDING' && !!trip.paymentId;
  }

  /** Sends `POST /api/bookings` again with the trip's own `travelId` and `paymentId`. */
  finishPayment(trip: MyTrip): void {
    if (this.finishingId() || this.cancelling() || !trip.paymentId) {
      return;
    }
    this.finishingId.set(trip.id);
    this.finishMessage.set('');
    this.cancelError.set('');

    const { travelId, paymentId } = trip;
    subscribeAndConfirm(() => this.bookingsService.subscribe(travelId, paymentId))
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ({ booking, final }) => {
          // PENDING: the same request goes again by itself; every Finish payment stays off.
          this.confirming.set(!final);
          if (!final) {
            return;
          }
          this.finishingId.set(null);
          if (booking.status === 'PENDING') {
            this.finishMessage.set(STILL_PENDING_MESSAGE);
          } else {
            this.load();
          }
        },
        error: (error: unknown) => {
          this.confirming.set(false);
          this.finishingId.set(null);
          if (notBooked(error)) {
            // The booking is gone: show why, then the list as the API sees it now.
            this.finishMessage.set(
              problemMessage(error, 'This payment can no longer be finished.'),
            );
            this.load();
          } else {
            this.finishMessage.set(problemMessage(error, FINISH_NO_ANSWER_MESSAGE));
          }
        },
      });
  }

  askCancel(trip: MyTrip): void {
    if (this.cancelling() || this.finishingId()) {
      return;
    }
    this.cancelError.set('');
    this.confirmingTrip.set(trip);
  }

  keepTrip(): void {
    if (!this.cancelling()) {
      this.confirmingTrip.set(null);
    }
  }

  confirmCancel(): void {
    const trip = this.confirmingTrip();
    if (!trip || this.cancelling()) {
      return;
    }

    this.cancelling.set(true);
    this.cancelError.set('');

    this.bookingsService.remove(trip.id).subscribe({
      next: () => this.afterCancel(),
      error: (error: unknown) => {
        this.cancelError.set(problemMessage(error, 'Unable to cancel this trip.'));
        // canCancel may be out of date: show the list as the API sees it now.
        this.afterCancel();
      },
    });
  }

  private euros(amount: number): string {
    return formatCurrency(amount, this.locale, '€', 'EUR');
  }

  /** Today's date in UTC (docs/contracts.md section 1), as `yyyy-MM-dd`. */
  private todayUtc(): string {
    return this.now().toISOString().slice(0, 10);
  }

  private afterCancel(): void {
    this.confirmingTrip.set(null);
    this.cancelling.set(false);
    this.load();
  }
}

function compare(a: string, b: string): number {
  if (a < b) {
    return -1;
  }
  return a > b ? 1 : 0;
}
