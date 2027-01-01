import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Observable, Subject, merge, of } from 'rxjs';

import { CurrentUser } from '../../core/auth/auth.models';
import { AuthService } from '../../core/auth/auth.service';
import { AddBookingRequest, Booking } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { User, UserName, UserPage } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { TravelersPage } from './travelers-page';

function booking(id: string, userId: string | null, travelId = 'travel-1'): Booking {
  return {
    id,
    travelId,
    userId,
    createdAt: '2026-12-17T00:00:00Z',
    status: 'CONFIRMED',
    amountPaid: 0,
    paidWith: null,
    paymentId: null,
    cancelledAt: null,
  };
}

const admin: CurrentUser = { id: 'admin-1', username: 'admin', role: 'ADMIN' };
const manager: CurrentUser = { id: 'manager-1', username: 'manager', role: 'TRAVEL_MANAGER' };

describe('TravelersPage', () => {
  let fixture: ComponentFixture<TravelersPage>;
  let currentUser$: () => Observable<CurrentUser>;
  let travelsResponse$: Subject<Travel[]>;
  let travelersResponse$: Subject<UserPage>;
  let bookingsResponse$: Subject<Booking[]>;
  let addResponse$: Subject<Booking>;
  let removeResponse$: Subject<void>;
  let addCalls: AddBookingRequest[];
  let removeCalls: string[];
  let listAllCalls: number;
  let listByManagerCalls: string[];
  let usersListCalls: number;
  let travelerPageRequests: Map<number, Subject<UserPage>>;
  let bookingRequests: { travelId: string; response$: Subject<Booking[]> }[];
  let namesRequests: { ids: readonly string[]; response$: Subject<UserName[]>; done: boolean }[];
  /** What `GET /api/users/names` knows. Ids missing here are left out of the answer. */
  let directory: Map<string, UserName>;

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

  const authServiceMock = {
    getCurrentUser: () => currentUser$(),
  };

  const travelsServiceMock = {
    listAll: () => {
      listAllCalls++;
      return travelsResponse$.asObservable();
    },
    listByManager: (managerId: string) => {
      listByManagerCalls.push(managerId);
      return travelsResponse$.asObservable();
    },
  };

  // Page 0 answers through travelersResponse$; later pages each get their own Subject.
  const usersServiceMock = {
    list: (params: { page?: number }) => {
      usersListCalls++;
      const page = params.page ?? 0;
      if (page === 0) {
        return travelersResponse$.asObservable();
      }
      const response$ = new Subject<UserPage>();
      travelerPageRequests.set(page, response$);
      return response$.asObservable();
    },
    findNames: (ids: readonly string[]) => {
      const response$ = new Subject<UserName[]>();
      namesRequests.push({ ids: [...ids], response$, done: false });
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
    currentUser$ = () => of(admin);
    travelsResponse$ = new Subject<Travel[]>();
    travelersResponse$ = new Subject<UserPage>();
    bookingsResponse$ = new Subject<Booking[]>();
    addResponse$ = new Subject<Booking>();
    removeResponse$ = new Subject<void>();
    addCalls = [];
    removeCalls = [];
    listAllCalls = 0;
    listByManagerCalls = [];
    usersListCalls = 0;
    travelerPageRequests = new Map();
    bookingRequests = [];
    namesRequests = [];
    directory = new Map([
      ['traveler-1', { id: 'traveler-1', fullName: 'Alice Smith', role: 'TRAVELER' }],
      ['traveler-2', { id: 'traveler-2', fullName: 'Bob Stone', role: 'TRAVELER' }],
      ['manager-2', { id: 'manager-2', fullName: 'Mona Manager', role: 'TRAVEL_MANAGER' }],
    ]);

    await TestBed.configureTestingModule({
      imports: [TravelersPage],
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: authServiceMock },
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

  /** Answers every open names request from `directory`, then renders. */
  function answerNames(): void {
    for (const request of namesRequests.filter((candidate) => !candidate.done)) {
      request.done = true;
      request.response$.next(
        request.ids.flatMap((id) => (directory.has(id) ? [directory.get(id)!] : [])),
      );
      request.response$.complete();
    }
    fixture.detectChanges();
  }

  function failNames(): void {
    for (const request of namesRequests.filter((candidate) => !candidate.done)) {
      request.done = true;
      request.response$.error(
        new HttpErrorResponse({
          status: 503,
          error: { detail: 'The user service is not available right now.' },
        }),
      );
    }
    fixture.detectChanges();
  }

  /** Renders the page down to the table: travel selected, travelers, bookings and names loaded. */
  function renderTravel(bookings: Booking[] = []): HTMLElement {
    createPage();
    travelsResponse$.next([travel]);
    fixture.detectChanges();
    if (fixture.componentInstance.isAdmin()) {
      travelersResponse$.next({
        content: [traveler],
        page: 0,
        size: 100,
        totalElements: 1,
        totalPages: 1,
      });
      fixture.detectChanges();
    }
    bookingsResponse$.next(bookings);
    fixture.detectChanges();
    answerNames();
    return fixture.nativeElement as HTMLElement;
  }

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

  function headers(): (string | undefined)[] {
    return Array.from(element().querySelectorAll('thead th')).map((th) => th.textContent?.trim());
  }

  function chooseTravel(travelId: string): void {
    const select = element().querySelector<HTMLSelectElement>('#travel-select')!;
    select.value = travelId;
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  function addButton(page: HTMLElement): HTMLButtonElement {
    const found = Array.from(page.querySelectorAll<HTMLButtonElement>('button')).find((candidate) =>
      candidate.textContent?.includes('Add traveler'),
    );
    if (!found) {
      throw new Error('Add traveler button not rendered');
    }
    return found;
  }

  /** Selects the traveler, clicks "Add traveler" and makes the API fail with this error. */
  function addAndFail(error: unknown): HTMLElement {
    const page = renderTravel();
    fixture.componentInstance.selectedTravelerId.set('traveler-1');
    fixture.detectChanges();

    addButton(page).click();
    addResponse$.error(error);
    fixture.detectChanges();
    return page;
  }

  function alertText(page: HTMLElement): string | undefined {
    return page.querySelector('.alert-danger')?.textContent?.trim();
  }

  it('should use the menu name as heading', () => {
    renderTravel();

    expect(element().querySelector('h1')?.textContent?.trim()).toBe('Subscribers');
  });

  describe('current user', () => {
    it('should load nothing until the role is known, and show an error with Retry', () => {
      const user$ = new Subject<CurrentUser>();
      currentUser$ = () => user$.asObservable();
      createPage();

      expect(outputs()).toEqual(['Loading your account...']);
      expect(listAllCalls).toBe(0);
      expect(listByManagerCalls).toEqual([]);
      expect(usersListCalls).toBe(0);

      user$.error(
        new HttpErrorResponse({ status: 503, error: { detail: 'User service unavailable.' } }),
      );
      fixture.detectChanges();

      expect(alertText(element())).toContain('User service unavailable.');
      expect(listAllCalls + listByManagerCalls.length + usersListCalls).toBe(0);

      currentUser$ = () => of(manager);
      button('Retry')!.click();
      fixture.detectChanges();

      expect(listByManagerCalls).toEqual(['manager-1']);
      expect(outputs()).toEqual(['Loading travels...']);
    });
  });

  describe('manager', () => {
    beforeEach(() => {
      currentUser$ = () => of(manager);
    });

    it('should load only their own travels and never call GET /api/users', () => {
      renderTravel([booking('booking-1', 'traveler-1')]);

      expect(listByManagerCalls).toEqual(['manager-1']);
      expect(listAllCalls).toBe(0);
      expect(usersListCalls).toBe(0);
    });

    it('should show names without the add form, username or email', () => {
      renderTravel([booking('booking-1', 'traveler-1'), booking('booking-2', 'traveler-2')]);

      expect(element().querySelector('#traveler-select')).toBeNull();
      expect(element().textContent).not.toContain('Add traveler');
      expect(headers()).toEqual(['Traveler', 'Actions']);
      expect(rows()).toEqual(['Alice Smith Remove', 'Bob Stone Remove']);
      expect(element().querySelector('a[href="/travelers/traveler-1"]')?.textContent?.trim()).toBe(
        'Alice Smith',
      );
      expect(namesRequests.map((request) => request.ids)).toEqual([['traveler-1', 'traveler-2']]);
    });

    it('should span the empty row over both columns', () => {
      renderTravel([]);

      expect(element().querySelector('tbody td')?.getAttribute('colspan')).toBe('2');
    });

    it('should remove a subscriber after confirmation and reload the list', () => {
      renderTravel([booking('booking-1', 'traveler-1'), booking('booking-2', 'traveler-2')]);

      button('Remove')!.click();
      fixture.detectChanges();
      button('Remove traveler')!.click();
      removeResponse$.next();
      removeResponse$.complete();
      fixture.detectChanges();

      expect(removeCalls).toEqual(['booking-1']);
      expect(bookingRequests).toHaveLength(2);

      bookingRequests[1].response$.next([booking('booking-2', 'traveler-2')]);
      fixture.detectChanges();
      answerNames();

      expect(rows()).toEqual(['Bob Stone Remove']);
    });

    it('should show the server detail when removing is refused', () => {
      renderTravel([booking('booking-1', 'traveler-1')]);

      button('Remove')!.click();
      fixture.detectChanges();
      button('Remove traveler')!.click();
      removeResponse$.error(
        new HttpErrorResponse({
          status: 409,
          error: { detail: 'This travel has already started.' },
        }),
      );
      fixture.detectChanges();

      expect(alertText(element())).toBe('This travel has already started.');
    });
  });

  describe('names', () => {
    it('should show a loading text, not "Unknown traveler", until the names arrive', () => {
      createPage();
      travelsResponse$.next([travel]);
      bookingsResponse$.next([booking('booking-1', 'traveler-1'), booking('booking-2', 'nobody')]);
      fixture.detectChanges();

      expect(rows().map((row) => row.split(' ').slice(0, 2).join(' '))).toEqual([
        'Loading name...',
        'Loading name...',
      ]);
      expect(element().textContent).not.toContain('Unknown traveler');

      answerNames();

      expect(rows()[0]).toContain('Alice Smith');
      expect(rows()[1]).toContain('Unknown traveler');
    });

    it('should send several calls of at most 50 ids, without nulls or duplicates', () => {
      const bookings = Array.from({ length: 120 }, (_, index) =>
        booking(`booking-${index}`, `user-${index}`),
      );
      bookings.push(booking('booking-null', null), booking('booking-dup', 'user-0'));

      renderTravel(bookings);

      expect(namesRequests.map((request) => request.ids.length)).toEqual([50, 50, 20]);
      expect(namesRequests.flatMap((request) => request.ids)).not.toContain(null);
      expect(new Set(namesRequests.flatMap((request) => request.ids)).size).toBe(120);
    });

    it('should send no names call without subscribers', () => {
      renderTravel([]);

      expect(namesRequests).toEqual([]);
      expect(rows()).toEqual(['No travelers are booked on this travel.']);
    });

    it('should send no names call when every subscriber was deleted', () => {
      renderTravel([booking('booking-1', null)]);

      expect(namesRequests).toEqual([]);
      expect(rows()).toEqual(['Deleted user — — Remove']);
    });

    it('should keep the list and Remove when the names call fails, and load them on Retry', () => {
      createPage();
      travelsResponse$.next([travel]);
      travelersResponse$.next({ content: [], page: 0, size: 100, totalElements: 0, totalPages: 1 });
      bookingsResponse$.next([booking('booking-1', 'traveler-1')]);
      fixture.detectChanges();
      failNames();

      expect(rows()).toEqual(['Unknown traveler — — Remove']);
      expect(element().querySelector('.names-error')?.textContent).toContain(
        'Names could not be loaded',
      );

      button('Retry')!.click();
      fixture.detectChanges();

      expect(namesRequests).toHaveLength(2);
      expect(rows()[0]).toContain('Loading name...');

      answerNames();

      expect(element().querySelector('.names-error')).toBeNull();
      expect(rows()).toEqual(['Alice Smith — — Remove']);
    });

    it('should still remove a subscriber after the names call failed', () => {
      createPage();
      travelsResponse$.next([travel]);
      bookingsResponse$.next([booking('booking-1', 'traveler-1')]);
      fixture.detectChanges();
      failNames();

      button('Remove')!.click();
      fixture.detectChanges();
      button('Remove traveler')!.click();
      removeResponse$.next();
      fixture.detectChanges();

      expect(removeCalls).toEqual(['booking-1']);
      expect(bookingRequests).toHaveLength(2);
    });

    it('should never show the names of the previous travel after switching', () => {
      const travel2: Travel = { ...travel, id: 'travel-2', title: 'Atlas Tour' };
      createPage();
      travelsResponse$.next([travel, travel2]);
      fixture.detectChanges();
      bookingRequests[0].response$.next([booking('booking-1', 'traveler-1')]);
      fixture.detectChanges();

      chooseTravel('travel-2');
      bookingRequests[1].response$.next([booking('booking-2', 'traveler-1', 'travel-2')]);
      fixture.detectChanges();

      // The first travel's names arrive late, with an old name: they must be ignored.
      namesRequests[0].done = true;
      namesRequests[0].response$.next([
        { id: 'traveler-1', fullName: 'Stale Name', role: 'TRAVELER' },
      ]);
      namesRequests[0].response$.complete();
      fixture.detectChanges();

      expect(element().textContent).not.toContain('Stale Name');
      expect(rows()[0]).toContain('Loading name...');

      answerNames();

      expect(rows()[0]).toContain('Alice Smith');
    });
  });

  describe('layout (TP-129)', () => {
    it('should show the travel dates in local mediumDate in the travel picker', () => {
      renderTravel();

      const option = element().querySelector<HTMLOptionElement>(
        '#travel-select option[value="travel-1"]',
      );
      expect(option?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
        'Morocco Tour (Jan 10, 2027 – Jan 15, 2027)',
      );
    });

    it('should give the table explicit roles and label each data cell for the phone cards', () => {
      renderTravel([booking('booking-1', 'traveler-1')]);

      const table = element().querySelector('table')!;
      expect(table.getAttribute('role')).toBe('table');
      expect(table.classList).toContain('data-table--stack');
      const cells = Array.from(table.querySelectorAll('tbody tr td'));
      expect(cells.map((cell) => cell.getAttribute('role'))).toEqual(Array(4).fill('cell'));
      expect(cells.map((cell) => cell.getAttribute('data-label'))).toEqual([
        null,
        'Username',
        'Email',
        null,
      ]);
    });

    it('should keep one full-width empty row when nobody is booked', () => {
      renderTravel();

      const cell = element().querySelector('tbody tr td')!;
      expect(cell.getAttribute('colspan')).toBe('4');
      expect(cell.classList).toContain('cell-empty');
    });

    it('should use a primary badge while places are free', () => {
      const open = renderTravel([booking('booking-1', 'traveler-1')]);
      expect(open.querySelector('.subscribers-occupancy')?.classList).toContain('text-bg-primary');
    });

    it('should use a warning badge when the travel is full', () => {
      // capacity is 2
      const full = renderTravel([booking('booking-1', 'traveler-1'), booking('booking-2', null)]);
      const badge = full.querySelector('.subscribers-occupancy')!;
      expect(badge.textContent?.trim()).toBe('2 / 2 occupied');
      expect(badge.classList).toContain('text-bg-warning');
    });

    it('should show the removal confirmation with Cancel first and a filled danger button', () => {
      renderTravel([booking('booking-1', 'traveler-1')]);
      button('Remove')!.click();
      fixture.detectChanges();

      const panel = element().querySelector('.alert-warning.confirm-panel')!;
      const actions = Array.from(panel.querySelectorAll('.confirm-panel__actions button'));
      expect(actions.map((action) => action.textContent?.trim())).toEqual([
        'Cancel',
        'Remove traveler',
      ]);
      expect(actions[0].classList).toContain('btn-outline-secondary');
      expect(actions[1].classList).toContain('btn-danger');
    });
  });

  describe('admin', () => {
    const travel2: Travel = { ...travel, id: 'travel-2', title: 'Atlas Tour', capacity: 5 };
    const travelServiceDown = new HttpErrorResponse({
      status: 503,
      error: {
        detail: 'The travel service is not available right now. Try again in a few seconds.',
      },
    });

    function travelerPage(content: User[], page: number, totalPages: number): UserPage {
      return { content, page, size: 100, totalElements: 101, totalPages };
    }

    it('should announce each loading state with an output element', () => {
      createPage();

      expect(outputs()).toEqual(['Loading travels...']);

      travelsResponse$.next([travel]);
      fixture.detectChanges();

      // Travels loaded: travelers and the selected travel's bookings are still loading.
      expect(outputs()).toEqual(['Loading available travelers...', 'Loading bookings...']);

      travelersResponse$.next(travelerPage([traveler], 0, 1));
      bookingsResponse$.next([]);
      fixture.detectChanges();

      expect(outputs()).toEqual([]);
      expect(element().querySelector('[role="status"]')).toBeNull();
    });

    it('should load every travel and the travelers, then select the first travel', () => {
      const page = createPage();

      travelsResponse$.next([travel]);
      travelersResponse$.next(travelerPage([traveler], 0, 1));

      expect(listAllCalls).toBe(1);
      expect(listByManagerCalls).toEqual([]);
      expect(page.selectedTravelId()).toBe('travel-1');
      expect(page.travelers()).toEqual([traveler]);
    });

    it('should show names, usernames and emails', () => {
      renderTravel([booking('booking-1', 'traveler-1')]);

      expect(headers()).toEqual(['Traveler', 'Username', 'Email', 'Actions']);
      expect(rows()).toEqual(['Alice Smith alice alice@example.com Remove']);
    });

    it('should show the name of a subscriber who is not a TRAVELER, with "—" and no id', () => {
      renderTravel([booking('booking-1', 'traveler-1'), booking('booking-2', 'manager-2')]);

      expect(rows()).toEqual([
        'Alice Smith alice alice@example.com Remove',
        'Mona Manager — — Remove',
      ]);
      expect(element().textContent).not.toContain('manager-2');
    });

    it('should show "Unknown traveler" and no id for a name the API left out', () => {
      renderTravel([booking('booking-1', 'traveler-1'), booking('booking-2', 'deleted-user')]);

      expect(rows()).toEqual([
        'Alice Smith alice alice@example.com Remove',
        'Unknown traveler — — Remove',
      ]);
      expect(element().textContent).not.toContain('deleted-user');
      expect(element().textContent).toContain('2 / 2 occupied');
    });

    it('should show "Deleted user" and no id for a booking without a user', () => {
      renderTravel([booking('booking-1', null)]);

      expect(rows()).toEqual(['Deleted user — — Remove']);
    });

    it('should say so when nobody is booked on the travel', () => {
      renderTravel([]);

      expect(rows()).toEqual(['No travelers are booked on this travel.']);
      expect(element().querySelector('tbody td')?.getAttribute('colspan')).toBe('4');
      expect(element().textContent).toContain('0 / 2 occupied');
    });

    it('should add a traveler and reload bookings', () => {
      const page = renderTravel();
      fixture.componentInstance.selectedTravelerId.set('traveler-1');
      fixture.detectChanges();

      addButton(page).click();
      addResponse$.next(booking('booking-1', 'traveler-1'));

      expect(addCalls).toEqual([{ travelId: 'travel-1', userId: 'traveler-1' }]);
      expect(fixture.componentInstance.adding()).toBe(false);
      expect(bookingRequests).toHaveLength(2);
    });

    // Texts sent by the booking service. The page must show them as they are (ADR-020).
    it.each([
      [409, 'This traveler is already booked on this travel.'],
      [409, 'This travel is full (capacity 2).'],
      [409, 'This travel has already started.'],
      [409, 'User traveler-1 is not a TRAVELER.'],
      [404, 'No user with id traveler-1.'],
      [503, 'The user service is not available right now. Try again in a few seconds.'],
    ])('should show the server detail as it is when adding fails with %i: %s', (status, detail) => {
      const page = addAndFail(
        new HttpErrorResponse({ status, error: { status, title: 'Conflict', detail } }),
      );

      expect(addCalls).toEqual([{ travelId: 'travel-1', userId: 'traveler-1' }]);
      expect(alertText(page)).toBe(detail);
    });

    it('should show the server 409 when the travel filled up after the page loaded', () => {
      const page = renderTravel([booking('booking-2', 'traveler-2')]);
      fixture.componentInstance.selectedTravelerId.set('traveler-1');
      fixture.detectChanges();

      addButton(page).click();
      addResponse$.error(
        new HttpErrorResponse({
          status: 409,
          error: { detail: 'This travel is full (capacity 2).' },
        }),
      );
      fixture.detectChanges();

      expect(alertText(page)).toBe('This travel is full (capacity 2).');
      expect(fixture.componentInstance.adding()).toBe(false);
    });

    it('should show the add fallback when the error has no detail', () => {
      const page = addAndFail(new HttpErrorResponse({ status: 409, error: null }));

      expect(alertText(page)).toBe('Unable to add traveler. Please try again.');
    });

    it('should display a network error when adding a traveler', () => {
      const page = addAndFail(new HttpErrorResponse({ status: 0, error: null }));

      expect(alertText(page)).toBe('Unable to connect to the server. Please try again.');
    });

    it('should block adding without a request when the loaded bookings fill the travel', () => {
      const page = renderTravel([
        booking('booking-1', 'traveler-2'),
        booking('booking-2', 'traveler-3'),
      ]);

      expect(page.textContent).toContain('2 / 2 occupied');
      expect(button('Travel is full')?.disabled).toBe(true);

      fixture.componentInstance.selectedTravelerId.set('traveler-1');
      fixture.componentInstance.addTraveler();
      fixture.detectChanges();

      expect(addCalls).toEqual([]);
      expect(page.querySelector('.alert-danger')).toBeNull();
    });

    it('should remove a traveler after confirmation', () => {
      renderTravel([booking('booking-1', 'traveler-1')]);

      button('Remove')!.click();
      fixture.detectChanges();
      expect(element().textContent).toContain('Remove this traveler from Morocco Tour?');

      button('Remove traveler')!.click();
      removeResponse$.next();
      removeResponse$.complete();
      fixture.detectChanges();

      expect(removeCalls).toEqual(['booking-1']);
      expect(fixture.componentInstance.deletingBooking()).toBeNull();
    });

    it('should keep the traveler when the removal is cancelled', () => {
      renderTravel([booking('booking-1', 'traveler-1')]);

      button('Remove')!.click();
      fixture.detectChanges();
      button('Cancel')!.click();
      fixture.detectChanges();

      expect(element().textContent).not.toContain('Confirm removal');
      expect(removeCalls).toEqual([]);
      expect(rows()).toEqual(['Alice Smith alice alice@example.com Remove']);
    });

    it('should display removal failure', () => {
      const page = createPage();
      travelsResponse$.next([travel]);
      page.deletingBooking.set(booking('booking-1', 'traveler-1'));

      page.removeTraveler();
      removeResponse$.error(
        new HttpErrorResponse({ status: 503, error: { detail: 'Booking service unavailable.' } }),
      );

      expect(page.actionError()).toBe('Booking service unavailable.');
    });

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

      bookingRequests[1].response$.next([booking('booking-1', 'traveler-1')]);
      fixture.detectChanges();
      answerNames();

      expect(element().querySelector('.alert-danger')).toBeNull();
      expect(rows()).toEqual(['Alice Smith alice alice@example.com Remove']);
    });

    it('should clear the travel details when no travel is selected', () => {
      renderTravel([booking('booking-1', 'traveler-1')]);

      chooseTravel('');

      expect(element().textContent).not.toContain('occupied');
      expect(element().querySelector('#traveler-select')).toBeNull();
      expect(element().querySelector('table')).toBeNull();
      expect(bookingRequests).toHaveLength(1);
    });

    it('should ignore stale booking responses after switching travels', () => {
      const page = createPage();
      travelsResponse$.next([travel, travel2]);

      page.selectTravel('travel-2');
      bookingsResponse$.next([booking('new', 'traveler-2', 'travel-2')]);

      expect(page.bookings().map((item) => item.travelId)).toEqual(['travel-2']);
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

    it('should display traveler loading failure', () => {
      const page = createPage();

      travelersResponse$.error(
        new HttpErrorResponse({ status: 503, error: { detail: 'User service unavailable.' } }),
      );

      expect(page.travelersError()).toBe('User service unavailable.');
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
