import { CommonModule } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { forkJoin } from 'rxjs';

import { Booking } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { problemMessage } from '../../core/http/problem-message';
import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { User } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';

@Component({
  selector: 'app-travelers-page',
  imports: [CommonModule, FormsModule],
  styleUrl: './travelers-page.scss',
  templateUrl: './travelers-page.html',
})
export class TravelersPage {
  private readonly travelsService = inject(TravelsService);
  private readonly bookingsService = inject(BookingsService);
  private readonly usersService = inject(UsersService);
  private bookingRequestSequence = 0;

  readonly travels = signal<Travel[]>([]);
  readonly travelers = signal<User[]>([]);
  readonly bookings = signal<Booking[]>([]);
  readonly selectedTravelId = signal('');
  readonly selectedTravelerId = signal('');
  readonly deletingBooking = signal<Booking | null>(null);

  readonly loadingTravels = signal(false);
  readonly loadingTravelers = signal(false);
  readonly loadingBookings = signal(false);
  readonly adding = signal(false);
  readonly removing = signal(false);

  readonly travelsError = signal('');
  readonly travelersError = signal('');
  readonly bookingsError = signal('');
  readonly actionError = signal('');

  readonly selectedTravel = computed(
    () => this.travels().find((travel) => travel.id === this.selectedTravelId()) ?? null,
  );

  readonly bookedTravelerIds = computed(
    () => new Set(this.bookings().map((booking) => booking.userId)),
  );

  readonly availableTravelers = computed(() => {
    const bookedIds = this.bookedTravelerIds();
    return this.travelers().filter((traveler) => !bookedIds.has(traveler.id));
  });

  readonly bookedTravelers = computed(() => {
    const travelerById = new Map(this.travelers().map((traveler) => [traveler.id, traveler]));
    return this.bookings().map((booking) => ({
      booking,
      // A null userId means the user was deleted (docs/contracts.md section 4).
      deletedUser: booking.userId === null,
      traveler: booking.userId === null ? null : (travelerById.get(booking.userId) ?? null),
    }));
  });

  constructor() {
    this.loadTravels();
    this.loadTravelers();
  }

  loadTravels(): void {
    this.loadingTravels.set(true);
    this.travelsError.set('');

    this.travelsService.listAll().subscribe({
      next: (travels) => {
        this.travels.set(travels);
        this.loadingTravels.set(false);

        if (!travels.some((travel) => travel.id === this.selectedTravelId())) {
          const firstTravel = travels[0];
          if (firstTravel) {
            this.selectTravel(firstTravel.id);
          } else {
            this.selectedTravelId.set('');
            this.bookings.set([]);
          }
        }
      },
      error: (error: unknown) => {
        this.travelsError.set(problemMessage(error, 'Unable to load travels.'));
        this.loadingTravels.set(false);
      },
    });
  }

  loadTravelers(): void {
    this.loadingTravelers.set(true);
    this.travelersError.set('');

    this.usersService.list({ role: 'TRAVELER', page: 0, size: 100 }).subscribe({
      next: (firstPage) => {
        if (firstPage.totalPages <= 1) {
          this.travelers.set(firstPage.content);
          this.loadingTravelers.set(false);
          return;
        }

        const remainingRequests = Array.from({ length: firstPage.totalPages - 1 }, (_, index) =>
          this.usersService.list({ role: 'TRAVELER', page: index + 1, size: 100 }),
        );

        forkJoin(remainingRequests).subscribe({
          next: (pages) => {
            this.travelers.set([...firstPage.content, ...pages.flatMap((page) => page.content)]);
            this.loadingTravelers.set(false);
          },
          error: (error: unknown) => {
            this.travelersError.set(problemMessage(error, 'Unable to load travelers.'));
            this.loadingTravelers.set(false);
          },
        });
      },
      error: (error: unknown) => {
        this.travelersError.set(problemMessage(error, 'Unable to load travelers.'));
        this.loadingTravelers.set(false);
      },
    });
  }

  selectTravel(travelId: string): void {
    this.selectedTravelId.set(travelId);
    this.selectedTravelerId.set('');
    this.actionError.set('');
    this.deletingBooking.set(null);
    this.loadBookings(travelId);
  }

  loadBookings(travelId = this.selectedTravelId(), sequence = ++this.bookingRequestSequence): void {
    if (!travelId) {
      this.bookings.set([]);
      return;
    }

    this.loadingBookings.set(true);
    this.bookingsError.set('');

    this.bookingsService.listForTravel(travelId).subscribe({
      next: (bookings) => {
        if (sequence !== this.bookingRequestSequence || travelId !== this.selectedTravelId()) {
          return;
        }
        this.bookings.set(bookings);
        this.loadingBookings.set(false);
      },
      error: (error: unknown) => {
        if (sequence !== this.bookingRequestSequence || travelId !== this.selectedTravelId()) {
          return;
        }
        this.bookingsError.set(problemMessage(error, 'Unable to load travelers for this travel.'));
        this.loadingBookings.set(false);
      },
    });
  }

  addTraveler(): void {
    const travel = this.selectedTravel();
    const travelerId = this.selectedTravelerId();

    if (!travel || !travelerId || this.adding()) {
      return;
    }

    // The template already shows "Travel is full" and disables the button. If this data is
    // out of date, the server answers 409 and its detail is shown.
    if (this.bookings().length >= travel.capacity) {
      return;
    }

    this.adding.set(true);
    this.actionError.set('');

    this.bookingsService.add({ travelId: travel.id, userId: travelerId }).subscribe({
      next: () => {
        this.selectedTravelerId.set('');
        this.loadBookings(travel.id);
        this.adding.set(false);
      },
      error: (error: unknown) => {
        this.actionError.set(problemMessage(error, 'Unable to add traveler. Please try again.'));
        this.adding.set(false);
      },
    });
  }

  openRemoveConfirmation(booking: Booking): void {
    if (this.removing()) {
      return;
    }
    this.actionError.set('');
    this.deletingBooking.set(booking);
  }

  closeRemoveConfirmation(): void {
    if (!this.removing()) {
      this.deletingBooking.set(null);
    }
  }

  removeTraveler(): void {
    const booking = this.deletingBooking();
    if (!booking || this.removing()) {
      return;
    }

    this.removing.set(true);
    this.actionError.set('');

    this.bookingsService.remove(booking.id).subscribe({
      next: () => {
        this.deletingBooking.set(null);
        this.loadBookings(this.selectedTravelId());
        this.removing.set(false);
      },
      error: (error: unknown) => {
        this.actionError.set(problemMessage(error, 'Unable to remove traveler.'));
        this.removing.set(false);
      },
    });
  }
}
