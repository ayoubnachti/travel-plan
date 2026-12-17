import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';

import { AddBookingRequest, Booking } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { User, UserPage } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { TravelersPage } from './travelers-page';

describe('TravelersPage', () => {
  let fixture: ComponentFixture<TravelersPage>;
  let travelsResponse$: Subject<Travel[]>;
  let travelersResponse$: Subject<UserPage>;
  let bookingsResponse$: Subject<Booking[]>;
  let addResponse$: Subject<Booking>;
  let removeResponse$: Subject<void>;
  let addCalls: AddBookingRequest[];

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
    add: (request: AddBookingRequest) => {
      addCalls.push(request);
      return addResponse$.asObservable();
    },
    remove: () => removeResponse$.asObservable(),
  };

  beforeEach(async () => {
    travelsResponse$ = new Subject<Travel[]>();
    travelersResponse$ = new Subject<UserPage>();
    bookingsResponse$ = new Subject<Booking[]>();
    addResponse$ = new Subject<Booking>();
    removeResponse$ = new Subject<void>();
    addCalls = [];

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
    fixture = TestBed.createComponent(TravelersPage);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  /** Renders the page down to the add form: travel selected, travelers and bookings loaded. */
  function renderTravel(bookings: Booking[] = []): HTMLElement {
    createPage();
    travelsResponse$.next([travel]);
    fixture.detectChanges();
    travelersResponse$.next({
      content: [traveler],
      page: 0,
      size: 100,
      totalElements: 1,
      totalPages: 1,
    });
    fixture.detectChanges();
    bookingsResponse$.next(bookings);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  function addButton(element: HTMLElement): HTMLButtonElement {
    const button = Array.from(element.querySelectorAll<HTMLButtonElement>('button')).find(
      (candidate) => candidate.textContent?.includes('Add traveler'),
    );
    if (!button) {
      throw new Error('Add traveler button not rendered');
    }
    return button;
  }

  /** Selects the traveler, clicks "Add traveler" and makes the API fail with this error. */
  function addAndFail(error: unknown): HTMLElement {
    const element = renderTravel();
    fixture.componentInstance.selectedTravelerId.set('traveler-1');
    fixture.detectChanges();

    addButton(element).click();
    addResponse$.error(error);
    fixture.detectChanges();
    return element;
  }

  function alertText(element: HTMLElement): string | undefined {
    return element.querySelector('.alert-danger')?.textContent?.trim();
  }

  it('should announce each loading state with an output element', () => {
    createPage();
    const element = fixture.nativeElement as HTMLElement;
    const outputs = () =>
      Array.from(element.querySelectorAll('output')).map((output) => output.textContent?.trim());

    expect(outputs()).toEqual(['Loading travels...']);

    travelsResponse$.next([travel]);
    fixture.detectChanges();

    // Travels loaded: travelers and the selected travel's bookings are still loading.
    expect(outputs()).toEqual(['Loading available travelers...', 'Loading bookings...']);

    travelersResponse$.next({
      content: [traveler],
      page: 0,
      size: 100,
      totalElements: 1,
      totalPages: 1,
    });
    bookingsResponse$.next([]);
    fixture.detectChanges();

    expect(outputs()).toEqual([]);
    expect(element.querySelector('[role="status"]')).toBeNull();
  });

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

  // Texts sent by the booking service (BookingWriter, BookingService, RemoteNotFoundException,
  // DependencyUnavailableException). The page must show them as they are (ADR-020).
  it.each([
    [409, 'This traveler is already booked on this travel.'],
    [409, 'This travel is full (capacity 2).'],
    [409, 'This travel has already started.'],
    [409, 'User traveler-1 is not a TRAVELER.'],
    [404, 'No user with id traveler-1.'],
    [503, 'The user service is not available right now. Try again in a few seconds.'],
  ])('should show the server detail as it is when adding fails with %i: %s', (status, detail) => {
    const element = addAndFail(
      new HttpErrorResponse({ status, error: { status, title: 'Conflict', detail } }),
    );

    expect(addCalls).toEqual([{ travelId: 'travel-1', userId: 'traveler-1' }]);
    expect(alertText(element)).toBe(detail);
  });

  it('should show the server 409 when the travel filled up after the page loaded', () => {
    // The page sees 1 of 2 places taken, so it lets the admin try; the server says full.
    const element = renderTravel([
      { id: 'booking-2', travelId: 'travel-1', userId: 'traveler-2', createdAt: '' },
    ]);
    fixture.componentInstance.selectedTravelerId.set('traveler-1');
    fixture.detectChanges();

    addButton(element).click();
    addResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'This travel is full (capacity 2).' },
      }),
    );
    fixture.detectChanges();

    expect(alertText(element)).toBe('This travel is full (capacity 2).');
    expect(fixture.componentInstance.adding()).toBe(false);
  });

  it('should show the add fallback when the error has no detail', () => {
    const element = addAndFail(new HttpErrorResponse({ status: 409, error: null }));

    expect(alertText(element)).toBe('Unable to add traveler. Please try again.');
  });

  it('should block adding without a request when the loaded bookings fill the travel', () => {
    const element = renderTravel([
      { id: 'booking-1', travelId: 'travel-1', userId: 'traveler-2', createdAt: '' },
      { id: 'booking-2', travelId: 'travel-1', userId: 'traveler-3', createdAt: '' },
    ]);
    const button = Array.from(element.querySelectorAll<HTMLButtonElement>('button')).find(
      (candidate) => candidate.textContent?.includes('Travel is full'),
    );

    expect(element.textContent).toContain('2 / 2 occupied');
    expect(button?.disabled).toBe(true);

    fixture.componentInstance.selectedTravelerId.set('traveler-1');
    fixture.componentInstance.addTraveler();
    fixture.detectChanges();

    expect(addCalls).toEqual([]);
    expect(element.querySelector('.alert-danger')).toBeNull();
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

  it('should show an empty travels state', () => {
    const page = createPage();

    travelsResponse$.next([]);

    expect(page.travels()).toEqual([]);
    expect(page.selectedTravelId()).toBe('');
  });

  it('should display travel loading failure', () => {
    const page = createPage();

    travelsResponse$.error(
      new HttpErrorResponse({
        status: 503,
        error: { detail: 'Travel service unavailable.' },
      }),
    );

    expect(page.travelsError()).toBe('Travel service unavailable.');
  });

  it('should display traveler loading failure', () => {
    const page = createPage();

    travelersResponse$.error(
      new HttpErrorResponse({
        status: 503,
        error: { detail: 'User service unavailable.' },
      }),
    );

    expect(page.travelersError()).toBe('User service unavailable.');
  });

  it('should display booking loading failure', () => {
    const page = createPage();
    travelsResponse$.next([travel]);

    bookingsResponse$.error(
      new HttpErrorResponse({
        status: 503,
        error: { detail: 'Booking service unavailable.' },
      }),
    );

    expect(page.bookingsError()).toBe('Booking service unavailable.');
  });

  it('should display a network error when adding a traveler', () => {
    const element = addAndFail(new HttpErrorResponse({ status: 0, error: null }));

    expect(alertText(element)).toBe('Unable to connect to the server. Please try again.');
  });

  it('should display removal failure', () => {
    const page = createPage();
    travelsResponse$.next([travel]);
    const booking: Booking = {
      id: 'booking-1',
      travelId: 'travel-1',
      userId: 'traveler-1',
      createdAt: '',
    };
    page.deletingBooking.set(booking);

    page.removeTraveler();
    removeResponse$.error(
      new HttpErrorResponse({
        status: 503,
        error: { detail: 'Booking service unavailable.' },
      }),
    );

    expect(page.actionError()).toBe('Booking service unavailable.');
  });
});
