import { CurrencyPipe, DatePipe, NgTemplateOutlet } from '@angular/common';
import { Component, InjectionToken, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { MyTrip, MyTripTravel } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { problemMessage } from '../../core/http/problem-message';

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
  imports: [CurrencyPipe, DatePipe, NgTemplateOutlet, RouterLink],
  styleUrl: './my-trips-page.scss',
  templateUrl: './my-trips-page.html',
})
export class MyTripsPage {
  private readonly bookingsService = inject(BookingsService);
  private readonly now = inject(MY_TRIPS_NOW);

  readonly trips = signal<MyTrip[]>([]);
  readonly loading = signal(false);
  readonly loaded = signal(false);
  readonly loadError = signal('');

  readonly confirmingTrip = signal<MyTrip | null>(null);
  readonly cancelling = signal(false);
  readonly cancelError = signal('');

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
        this.loaded.set(true);
        this.loading.set(false);
      },
      error: (error: unknown) => {
        this.loadError.set(problemMessage(error, 'Unable to load your trips.'));
        this.loading.set(false);
      },
    });
  }

  /** Why an upcoming trip with details has no Cancel button. */
  closedReason(trip: MyTrip): string {
    // A trip that starts today has not started yet (docs/contracts.md section 4).
    return trip.travel && trip.travel.startDate < this.todayUtc()
      ? 'The trip has started.'
      : 'Cancelling is closed: fewer than 3 days left.';
  }

  askCancel(trip: MyTrip): void {
    if (this.cancelling()) {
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
