import { CommonModule } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { forkJoin } from 'rxjs';

import { CurrentUser } from '../../core/auth/auth.models';
import { AuthService } from '../../core/auth/auth.service';
import { Booking } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { problemMessage } from '../../core/http/problem-message';
import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { User } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { PageHeader } from '../../shared/page-header';

/** `GET /api/users/names` takes 1 to 50 ids (docs/contracts.md section 2). */
const NAMES_BATCH_SIZE = 50;

export interface SubscriberRow {
  booking: Booking;
  /** The name to show, or `null` while the names are still loading. */
  name: string | null;
  /** Admin only: the loaded account, for username and email. */
  traveler: User | null;
}

/**
 * Subscribers of a travel (docs/contracts.md section 10). A manager sees their own travels and
 * the names only; the admin sees every travel, usernames and emails, and can add a traveler.
 */
@Component({
  selector: 'app-travelers-page',
  imports: [CommonModule, FormsModule, PageHeader, RouterLink],
  styleUrl: './travelers-page.scss',
  templateUrl: './travelers-page.html',
})
export class TravelersPage {
  private readonly authService = inject(AuthService);
  private readonly travelsService = inject(TravelsService);
  private readonly bookingsService = inject(BookingsService);
  private readonly usersService = inject(UsersService);
  private bookingRequestSequence = 0;
  private namesRequestSequence = 0;

  readonly currentUser = signal<CurrentUser | null>(null);
  readonly isAdmin = computed(() => this.currentUser()?.role === 'ADMIN');

  readonly travels = signal<Travel[]>([]);
  readonly travelers = signal<User[]>([]);
  readonly bookings = signal<Booking[]>([]);
  /** Full names by user id, from `GET /api/users/names`. */
  readonly namesById = signal<ReadonlyMap<string, string>>(new Map());
  readonly selectedTravelId = signal('');
  readonly selectedTravelerId = signal('');
  readonly deletingBooking = signal<Booking | null>(null);

  readonly loadingUser = signal(false);
  readonly loadingTravels = signal(false);
  readonly loadingTravelers = signal(false);
  readonly loadingBookings = signal(false);
  readonly loadingNames = signal(false);
  readonly adding = signal(false);
  readonly removing = signal(false);

  readonly userError = signal('');
  readonly travelsError = signal('');
  readonly travelersError = signal('');
  readonly bookingsError = signal('');
  readonly namesError = signal('');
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

  readonly subscribers = computed<SubscriberRow[]>(() => {
    const travelerById = new Map(this.travelers().map((traveler) => [traveler.id, traveler]));
    const names = this.namesById();
    const loadingNames = this.loadingNames();

    return this.bookings().map((booking) => {
      const userId = booking.userId;
      if (userId === null) {
        // A null userId means the user was deleted (docs/contracts.md section 4).
        return { booking, name: 'Deleted user', traveler: null };
      }
      const name = names.get(userId) ?? (loadingNames ? null : 'Unknown traveler');
      return { booking, name, traveler: travelerById.get(userId) ?? null };
    });
  });

  constructor() {
    this.loadCurrentUser();
  }

  /** Nothing else loads until the role is known: it decides which travels and calls are allowed. */
  loadCurrentUser(): void {
    this.loadingUser.set(true);
    this.userError.set('');

    this.authService.getCurrentUser().subscribe({
      next: (user) => {
        this.currentUser.set(user);
        this.loadingUser.set(false);
        this.loadTravels();
        // GET /api/users is ADMIN only: a manager gets 403.
        if (this.isAdmin()) {
          this.loadTravelers();
        }
      },
      error: (error: unknown) => {
        this.userError.set(problemMessage(error, 'Unable to load your account.'));
        this.loadingUser.set(false);
      },
    });
  }

  loadTravels(): void {
    const user = this.currentUser();
    if (!user) {
      return;
    }

    this.loadingTravels.set(true);
    this.travelsError.set('');

    const request = this.isAdmin()
      ? this.travelsService.listAll()
      : this.travelsService.listByManager(user.id);

    request.subscribe({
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
            this.clearNames();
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
    if (!this.isAdmin()) {
      return;
    }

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
    // The names of the previous list must never show next to the new one.
    this.clearNames();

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
        this.loadNames();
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

  /**
   * Names of the loaded subscribers, for both roles. At most 50 ids per call, no call without
   * ids. If it fails, the list stays usable and shows "Unknown traveler".
   */
  loadNames(): void {
    const sequence = ++this.namesRequestSequence;
    const ids = [
      ...new Set(
        this.bookings()
          .map((booking) => booking.userId)
          .filter((id): id is string => id !== null),
      ),
    ];

    this.namesById.set(new Map());
    this.namesError.set('');

    if (!ids.length) {
      this.loadingNames.set(false);
      return;
    }

    const batches: string[][] = [];
    for (let start = 0; start < ids.length; start += NAMES_BATCH_SIZE) {
      batches.push(ids.slice(start, start + NAMES_BATCH_SIZE));
    }

    this.loadingNames.set(true);
    forkJoin(batches.map((batch) => this.usersService.findNames(batch))).subscribe({
      next: (answers) => {
        if (sequence !== this.namesRequestSequence) {
          return;
        }
        this.namesById.set(new Map(answers.flat().map((user) => [user.id, user.fullName])));
        this.loadingNames.set(false);
      },
      error: (error: unknown) => {
        if (sequence !== this.namesRequestSequence) {
          return;
        }
        this.namesError.set(problemMessage(error, 'Unable to load the names.'));
        this.loadingNames.set(false);
      },
    });
  }

  addTraveler(): void {
    const travel = this.selectedTravel();
    const travelerId = this.selectedTravelerId();

    if (!this.isAdmin() || !travel || !travelerId || this.adding()) {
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

  /** Drops the names and makes any names answer still on its way be ignored. */
  private clearNames(): void {
    this.namesRequestSequence++;
    this.namesById.set(new Map());
    this.namesError.set('');
    this.loadingNames.set(false);
  }
}
