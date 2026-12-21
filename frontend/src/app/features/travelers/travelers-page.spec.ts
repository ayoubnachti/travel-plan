import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Subject, merge } from 'rxjs';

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
  let removeCalls: string[];
  let travelerPageRequests: Map<number, Subject<UserPage>>;
  let bookingRequests: { travelId: string; response$: Subject<Booking[]> }[];

  const travel: Travel = {
    id: 'travel-1',
    title: 'Morocco Tour',
    description: 'Marrakech and Sahara',
    startDate: '2027-01-10',
    endDate: '2027-01-15',
    durationDays: 5,
    capacity: 2,
    price: 499.99,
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

  // Page 0 answers through travelersResponse$; later pages each get their own Subject.
  const usersServiceMock = {
    list: (params: { page?: number }) => {
      const page = params.page ?? 0;
      if (page === 0) {
        return travelersResponse$.asObservable();
      }
      const response$ = new Subject<UserPage>();
      travelerPageRequests.set(page, response$);
      return response$.asObservable();
    },
  };

  // Each bookings request gets its own Subject (to answer one request only) and also
  // receives bookingsResponse$ (to answer the current request, as the older tests do).
  const bookingsServiceMock = {
    listForTravel: (travelId: string) => {
      const response$ = new Subject<Booking[]>();
      bookingRequests.push({ travelId, response$ });
      return merge(bookingsResponse$, response$);
    },
    add: (request: AddBookingRequest) => {
      addCalls.push(request);
      return addResponse$.asObservable();
    },
    remove: (bookingId: string) => {
      removeCalls.push(bookingId);
      return removeResponse$.asObservable();
    },
  };

  beforeEach(async () => {
    travelsResponse$ = new Subject<Travel[]>();
    travelersResponse$ = new Subject<UserPage>();
    bookingsResponse$ = new Subject<Booking[]>();
    addResponse$ = new Subject<Booking>();
    removeResponse$ = new Subject<void>();
    addCalls = [];
    removeCalls = [];
    travelerPageRequests = new Map();
    bookingRequests = [];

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

  describe('states seen by the admin', () => {
    const travel2: Travel = { ...travel, id: 'travel-2', title: 'Atlas Tour', capacity: 5 };
    const travelServiceDown = new HttpErrorResponse({
      status: 503,
      error: {
        detail: 'The travel service is not available right now. Try again in a few seconds.',
      },
    });

    function element(): HTMLElement {
      return fixture.nativeElement as HTMLElement;
    }

    function button(label: string): HTMLButtonElement | undefined {
      return Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
        (candidate) => candidate.textContent?.trim() === label,
      );
    }

    function outputs(): (string | undefined)[] {
      return Array.from(element().querySelectorAll('output')).map((o) => o.textContent?.trim());
    }

    /** Each table row as its cell texts joined by one space. */
    function rows(): string[] {
      return Array.from(element().querySelectorAll('tbody tr')).map((row) =>
        Array.from(row.querySelectorAll('td'))
          .map((cell) => cell.textContent?.trim())
          .join(' '),
      );
    }

    function chooseTravel(travelId: string): void {
      const select = element().querySelector<HTMLSelectElement>('#travel-select')!;
      select.value = travelId;
      select.dispatchEvent(new Event('change'));
      fixture.detectChanges();
    }

    function travelerPage(content: User[], page: number, totalPages: number): UserPage {
      return { content, page, size: 100, totalElements: 101, totalPages };
    }

    it('should say so when there are no travels', () => {
      createPage();
      travelsResponse$.next([]);
      fixture.detectChanges();

      expect(element().querySelector('.alert-secondary')?.textContent?.trim()).toBe(
        'No travels are available.',
      );
      expect(element().querySelector('#traveler-select')).toBeNull();
      expect(bookingRequests).toEqual([]);
    });

    it('should show a travels load error and load again on Retry', () => {
      createPage();
      travelsResponse$.error(travelServiceDown);
      fixture.detectChanges();

      expect(alertText(element())).toContain('The travel service is not available right now.');

      travelsResponse$ = new Subject<Travel[]>();
      button('Retry')!.click();
      fixture.detectChanges();

      expect(outputs()).toEqual(['Loading travels...']);

      travelsResponse$.next([travel]);
      fixture.detectChanges();

      expect(element().querySelector('.alert-danger')).toBeNull();
      expect(element().querySelector('h2')?.textContent).toContain('Morocco Tour');
    });

    it('should show a bookings load error and load the bookings again on Retry', () => {
      createPage();
      travelsResponse$.next([travel]);
      travelersResponse$.next(travelerPage([traveler], 0, 1));
      bookingRequests[0].response$.error(travelServiceDown);
      fixture.detectChanges();

      expect(alertText(element())).toContain('The travel service is not available right now.');
      expect(element().querySelector('table')).toBeNull();

      button('Retry')!.click();
      fixture.detectChanges();

      expect(outputs()).toEqual(['Loading bookings...']);
      expect(bookingRequests.map((request) => request.travelId)).toEqual(['travel-1', 'travel-1']);

      bookingRequests[1].response$.next([
        { id: 'booking-1', travelId: 'travel-1', userId: 'traveler-1', createdAt: '' },
      ]);
      fixture.detectChanges();

      expect(element().querySelector('.alert-danger')).toBeNull();
      expect(rows()).toEqual(['Alice Smith alice alice@example.com Remove']);
    });

    it('should list booked travelers and mark a booking whose user no longer exists', () => {
      renderTravel([
        { id: 'booking-1', travelId: 'travel-1', userId: 'traveler-1', createdAt: '' },
        { id: 'booking-2', travelId: 'travel-1', userId: 'deleted-user', createdAt: '' },
      ]);

      expect(rows()).toEqual([
        'Alice Smith alice alice@example.com Remove',
        'Unknown traveler deleted-user — Remove',
      ]);
      expect(element().textContent).toContain('2 / 2 occupied');
    });

    it('should say so when nobody is booked on the travel', () => {
      renderTravel([]);

      expect(rows()).toEqual(['No travelers are booked on this travel.']);
      expect(element().textContent).toContain('0 / 2 occupied');
    });

    it('should clear the travel details when no travel is selected', () => {
      renderTravel([
        { id: 'booking-1', travelId: 'travel-1', userId: 'traveler-1', createdAt: '' },
      ]);

      chooseTravel('');

      expect(element().textContent).not.toContain('occupied');
      expect(element().querySelector('#traveler-select')).toBeNull();
      expect(element().querySelector('table')).toBeNull();
      expect(bookingRequests).toHaveLength(1);
    });

    it('should ignore a late error from the previous travel after switching', () => {
      createPage();
      travelsResponse$.next([travel, travel2]);
      travelersResponse$.next(travelerPage([traveler], 0, 1));
      fixture.detectChanges();

      chooseTravel('travel-2');
      bookingRequests[0].response$.error(travelServiceDown);
      bookingRequests[1].response$.next([]);
      fixture.detectChanges();

      expect(bookingRequests.map((request) => request.travelId)).toEqual(['travel-1', 'travel-2']);
      expect(element().querySelector('h2')?.textContent).toContain('Atlas Tour');
      expect(element().querySelector('.alert-danger')).toBeNull();
      expect(rows()).toEqual(['No travelers are booked on this travel.']);
    });

    it('should keep the traveler when the removal is cancelled', () => {
      renderTravel([
        { id: 'booking-1', travelId: 'travel-1', userId: 'traveler-1', createdAt: '' },
      ]);

      button('Remove')!.click();
      fixture.detectChanges();

      expect(element().textContent).toContain('Remove this traveler from Morocco Tour?');

      button('Cancel')!.click();
      fixture.detectChanges();

      expect(element().textContent).not.toContain('Confirm removal');
      expect(removeCalls).toEqual([]);
      expect(rows()).toEqual(['Alice Smith alice alice@example.com Remove']);
    });

    it('should load every page of travelers into the add list', () => {
      const bob: User = { ...traveler, id: 'traveler-2', username: 'bob', fullName: 'Bob Stone' };

      createPage();
      travelsResponse$.next([travel]);
      bookingsResponse$.next([]);
      travelersResponse$.next(travelerPage([traveler], 0, 2));
      fixture.detectChanges();

      expect(outputs()).toEqual(['Loading available travelers...']);

      travelerPageRequests.get(1)!.next(travelerPage([bob], 1, 2));
      travelerPageRequests.get(1)!.complete();
      fixture.detectChanges();

      const options = Array.from(
        element().querySelectorAll<HTMLOptionElement>('#traveler-select option'),
      ).map((option) => option.textContent?.trim());
      expect(options).toEqual(['Select a TRAVELER', 'Alice Smith (alice)', 'Bob Stone (bob)']);
    });

    it('should show an error with Retry when a later travelers page fails', () => {
      createPage();
      travelsResponse$.next([travel]);
      bookingsResponse$.next([]);
      travelersResponse$.next(travelerPage([traveler], 0, 2));
      travelerPageRequests.get(1)!.error(
        new HttpErrorResponse({
          status: 503,
          error: {
            detail: 'The user service is not available right now. Try again in a few seconds.',
          },
        }),
      );
      fixture.detectChanges();

      expect(alertText(element())).toContain('The user service is not available right now.');
      expect(button('Retry')).toBeTruthy();
      expect(element().querySelector('#traveler-select')).toBeNull();
    });
  });
});
