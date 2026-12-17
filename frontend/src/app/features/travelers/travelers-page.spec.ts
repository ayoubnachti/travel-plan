import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';

import { Booking } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { User, UserPage } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { TravelersPage } from './travelers-page';

describe('TravelersPage', () => {
  let travelsResponse$: Subject<Travel[]>;
  let travelersResponse$: Subject<UserPage>;
  let bookingsResponse$: Subject<Booking[]>;
  let addResponse$: Subject<Booking>;
  let removeResponse$: Subject<void>;

  const travel: Travel = {
    id: 'travel-1',
    title: 'Morocco Tour',
    description: 'Marrakech and Sahara',
    startDate: '2027-01-10',
    endDate: '2027-01-15',
    durationDays: 5,
    capacity: 2,
    managerId: 'manager-1',
    version: 0,
    destinations: [],
    activities: [],
    accommodations: [],
    transports: [],
  };

  const traveler: User = {
    id: 'traveler-1',
    username: 'alice',
    email: 'alice@example.com',
    fullName: 'Alice Smith',
    role: 'TRAVELER',
    createdAt: '2026-12-16T10:00:00Z',
    updatedAt: '2026-12-16T10:00:00Z',
  };

  const travelsServiceMock = {
    listAll: () => travelsResponse$.asObservable(),
  };

  const usersServiceMock = {
    list: () => travelersResponse$.asObservable(),
  };

  const bookingsServiceMock = {
    listForTravel: () => bookingsResponse$.asObservable(),
    add: () => addResponse$.asObservable(),
    remove: () => removeResponse$.asObservable(),
  };

  beforeEach(async () => {
    travelsResponse$ = new Subject<Travel[]>();
    travelersResponse$ = new Subject<UserPage>();
    bookingsResponse$ = new Subject<Booking[]>();
    addResponse$ = new Subject<Booking>();
    removeResponse$ = new Subject<void>();

    await TestBed.configureTestingModule({
      imports: [TravelersPage],
      providers: [
        { provide: TravelsService, useValue: travelsServiceMock },
        { provide: UsersService, useValue: usersServiceMock },
        { provide: BookingsService, useValue: bookingsServiceMock },
      ],
    }).compileComponents();
  });

  function createPage(): TravelersPage {
    return TestBed.createComponent(TravelersPage).componentInstance;
  }

  it('should load travels and select the first travel', () => {
    const page = createPage();

    travelsResponse$.next([travel]);
    travelersResponse$.next({
      content: [traveler],
      page: 0,
      size: 100,
      totalElements: 1,
      totalPages: 1,
    });

    expect(page.selectedTravelId()).toBe('travel-1');
    expect(page.travelers()).toEqual([traveler]);
  });

  it('should load bookings for the selected travel', () => {
    const page = createPage();
    travelsResponse$.next([travel]);
    bookingsResponse$.next([
      {
        id: 'booking-1',
        travelId: 'travel-1',
        userId: 'traveler-1',
        createdAt: '2026-12-17T00:00:00Z',
      },
    ]);

    expect(page.bookings()).toHaveLength(1);
  });

  it('should add a traveler and reload bookings', () => {
    const page = createPage();
    travelsResponse$.next([travel]);
    travelersResponse$.next({
      content: [traveler],
      page: 0,
      size: 100,
      totalElements: 1,
      totalPages: 1,
    });
    page.selectedTravelerId.set('traveler-1');

    page.addTraveler();
    addResponse$.next({
      id: 'booking-1',
      travelId: 'travel-1',
      userId: 'traveler-1',
      createdAt: '2026-12-17T00:00:00Z',
    });

    expect(page.adding()).toBe(false);
  });

  it('should display duplicate booking conflict', () => {
    const page = createPage();
    travelsResponse$.next([travel]);
    page.selectedTravelerId.set('traveler-1');
    page.addTraveler();

    addResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'This traveler is already booked for this travel.' },
      }),
    );

    expect(page.actionError()).toContain('already booked');
  });

  it('should display capacity conflict', () => {
    const page = createPage();
    travelsResponse$.next([travel]);
    page.bookings.set([
      { id: 'booking-1', travelId: 'travel-1', userId: 'traveler-1', createdAt: '' },
      { id: 'booking-2', travelId: 'travel-1', userId: 'traveler-2', createdAt: '' },
    ]);
    page.selectedTravelerId.set('traveler-3');

    page.addTraveler();

    expect(page.actionError()).toBe('This travel is full (capacity 2).');
  });

  it('should remove a traveler after confirmation', () => {
    const page = createPage();
    travelsResponse$.next([travel]);
    const booking: Booking = {
      id: 'booking-1',
      travelId: 'travel-1',
      userId: 'traveler-1',
      createdAt: '',
    };
    page.bookings.set([booking]);

    page.openRemoveConfirmation(booking);
    expect(page.deletingBooking()).toBe(booking);

    page.removeTraveler();
    removeResponse$.next();
    removeResponse$.complete();

    expect(page.deletingBooking()).toBeNull();
  });

  it('should ignore stale booking responses after switching travels', () => {
    const page = createPage();
    travelsResponse$.next([
      travel,
      { ...travel, id: 'travel-2', title: 'Atlas Tour', capacity: 5 },
    ]);

    page.selectTravel('travel-2');
    page.bookings.set([{ id: 'stale', travelId: 'travel-1', userId: 'traveler-1', createdAt: '' }]);
    bookingsResponse$.next([
      { id: 'new', travelId: 'travel-2', userId: 'traveler-2', createdAt: '' },
    ]);

    expect(page.bookings()[0].travelId).toBe('travel-2');
  });
});
