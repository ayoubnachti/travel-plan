import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Subject } from 'rxjs';

import { CurrentUser } from '../../core/auth/auth.models';
import { AuthService } from '../../core/auth/auth.service';
import { Booking, BookingStatus, MyTrip, PlacesLeft } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { Travel } from '../../core/travels/travel.models';
import { SUBSCRIBE_PANEL_NOW, SubscribePanel } from './subscribe-panel';

// Today in UTC is 2027-01-07 for every test.
const NOW = new Date('2027-01-07T12:00:00Z');

const TRAVELER: CurrentUser = { id: 'traveler-1', username: 'traveler', role: 'TRAVELER' };
const MANAGER: CurrentUser = { id: 'manager-1', username: 'manager', role: 'TRAVEL_MANAGER' };

const LOADING_TEXT = 'Loading places and subscription...';
const SUBSCRIBED_TEXT = 'You are subscribed.';
const CLOSED_TEXT = 'Subscriptions are closed: they close 3 days before the travel starts.';

function travel(changes: Partial<Travel> = {}): Travel {
  return {
    id: 'travel-1',
    title: 'Desert week',
    description: null,
    startDate: '2027-02-01',
    endDate: '2027-02-07',
    durationDays: 7,
    capacity: 12,
    price: 499,
    managerId: 'manager-1',
    version: 1,
    destinations: [],
    activities: [],
    accommodations: [],
    transports: [],
    ...changes,
  };
}

function trip(travelId: string, status: BookingStatus): MyTrip {
  return {
    id: `booking-${travelId}-${status}`,
    travelId,
    userId: 'traveler-1',
    createdAt: '2026-12-01T10:00:00Z',
    status,
    amountPaid: 0,
    paidWith: null,
    paymentId: null,
    cancelledAt: status === 'CANCELLED' ? '2026-12-02T10:00:00Z' : null,
    canCancel: status !== 'CANCELLED',
    travel: null,
  };
}

function places(placesLeft: number, capacity = 12, travelId = 'travel-1'): PlacesLeft {
  return { travelId, capacity, placesLeft };
}

function problem(status: number, detail?: string): HttpErrorResponse {
  return new HttpErrorResponse({ status, error: detail ? { detail } : null });
}

describe('SubscribePanel', () => {
  let fixture: ComponentFixture<SubscribePanel>;
  let userRequests: Subject<CurrentUser>[];
  let tripsRequests: Subject<MyTrip[]>[];
  let placesRequests: { travelId: string; response$: Subject<PlacesLeft> }[];
  let subscribeRequests: { travelId: string; response$: Subject<Booking> }[];

  const authServiceMock = {
    getCurrentUser: () => {
      const response$ = new Subject<CurrentUser>();
      userRequests.push(response$);
      return response$.asObservable();
    },
  };

  const bookingsServiceMock = {
    myTrips: () => {
      const response$ = new Subject<MyTrip[]>();
      tripsRequests.push(response$);
      return response$.asObservable();
    },
    places: (travelId: string) => {
      const response$ = new Subject<PlacesLeft>();
      placesRequests.push({ travelId, response$ });
      return response$.asObservable();
    },
    subscribe: (travelId: string) => {
      const response$ = new Subject<Booking>();
      subscribeRequests.push({ travelId, response$ });
      return response$.asObservable();
    },
  };

  beforeEach(async () => {
    userRequests = [];
    tripsRequests = [];
    placesRequests = [];
    subscribeRequests = [];

    await TestBed.configureTestingModule({
      imports: [SubscribePanel],
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: authServiceMock },
        { provide: BookingsService, useValue: bookingsServiceMock },
        { provide: SUBSCRIBE_PANEL_NOW, useValue: () => NOW },
      ],
    }).compileComponents();
  });

  function answer<T>(subject: Subject<T> | undefined, value: T): void {
    subject!.next(value);
    subject!.complete();
    fixture.detectChanges();
  }

  function fail<T>(subject: Subject<T> | undefined, error: unknown): void {
    subject!.error(error);
    fixture.detectChanges();
  }

  function create(selected: Travel = travel()): void {
    fixture = TestBed.createComponent(SubscribePanel);
    fixture.componentRef.setInput('travel', selected);
    fixture.detectChanges();
  }

  /** Creates the panel and answers its three first calls. */
  function render(
    selected: Travel,
    user: CurrentUser,
    trips: MyTrip[],
    placesLeft: PlacesLeft = places(4),
  ): void {
    create(selected);
    answer(userRequests.at(-1), user);
    answer(tripsRequests.at(-1), trips);
    answer(placesRequests.at(-1)?.response$, placesLeft);
  }

  function text(): string {
    return (fixture.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ').trim();
  }

  function statusText(): string {
    return (fixture.nativeElement as HTMLElement)
      .querySelector('.subscribe-status')!
      .textContent!.replace(/\s+/g, ' ')
      .trim();
  }

  function subscribeButton(): HTMLButtonElement | null {
    return (fixture.nativeElement as HTMLElement).querySelector(
      '.subscribe-status button.btn-primary',
    );
  }

  describe('what it shows', () => {
    it('shows the loading text, and no button, until the user, /me and the places all answered', () => {
      create();
      expect(text()).toContain(LOADING_TEXT);
      expect(subscribeButton()).toBeNull();

      answer(userRequests[0], TRAVELER);
      answer(tripsRequests[0], []);
      expect(text()).toContain(LOADING_TEXT);
      expect(text()).not.toContain('places left');
      expect(subscribeButton()).toBeNull();

      answer(placesRequests[0].response$, places(4));
      expect(text()).not.toContain(LOADING_TEXT);
      expect(text()).toContain('4 of 12 places left');
      expect(subscribeButton()?.textContent?.trim()).toBe('Subscribe');
    });

    it('keeps the loading text until the last call fails', () => {
      create();
      answer(placesRequests[0].response$, places(4));
      answer(userRequests[0], TRAVELER);
      expect(text()).toContain(LOADING_TEXT);

      fail(tripsRequests[0], problem(503, 'Booking is not available.'));
      expect(text()).not.toContain(LOADING_TEXT);
      expect(statusText()).toContain('Booking is not available.');
    });

    it('tells the manager of the travel that they manage it', () => {
      render(travel(), MANAGER, []);

      expect(statusText()).toBe('You manage this travel.');
      expect(subscribeButton()).toBeNull();
    });

    it.each<BookingStatus>(['CONFIRMED', 'PENDING'])(
      'shows "subscribed" and a link to My trips for a %s booking',
      (status) => {
        render(travel(), TRAVELER, [trip('other-travel', 'CANCELLED'), trip('travel-1', status)]);

        expect(statusText()).toBe(`${SUBSCRIBED_TEXT} See my trips`);
        const link = (fixture.nativeElement as HTMLElement).querySelector('.subscribe-status a');
        expect(link?.getAttribute('href')).toBe('/my-trips');
        expect(subscribeButton()).toBeNull();
      },
    );

    it('does not count a cancelled booking, or one on another travel', () => {
      render(travel(), TRAVELER, [
        trip('travel-1', 'CANCELLED'),
        trip('other-travel', 'CONFIRMED'),
      ]);

      expect(subscribeButton()?.textContent?.trim()).toBe('Subscribe');
    });

    it.each([
      ['2 days', '2027-01-09'],
      ['0 days (starts today)', '2027-01-07'],
      ['-1 day (has started)', '2027-01-06'],
    ])('shows the closed text with %s left', (_label, startDate) => {
      render(travel({ startDate, endDate: '2027-01-20' }), TRAVELER, []);

      expect(statusText()).toBe(CLOSED_TEXT);
      expect(subscribeButton()).toBeNull();
    });

    it('shows the button with exactly 3 days left', () => {
      render(travel({ startDate: '2027-01-10', endDate: '2027-01-20' }), TRAVELER, []);

      expect(subscribeButton()).not.toBeNull();
    });

    it('shows "full" when no place is left', () => {
      render(travel(), TRAVELER, [], places(0));

      expect(text()).toContain('0 of 12 places left');
      expect(statusText()).toBe('This travel is full.');
      expect(subscribeButton()).toBeNull();
    });

    it('shows the first true line: manager before subscribed', () => {
      render(travel(), MANAGER, [trip('travel-1', 'CONFIRMED')]);

      expect(statusText()).toBe('You manage this travel.');
    });

    it('shows the first true line: subscribed before closed and full', () => {
      render(
        travel({ startDate: '2027-01-08', endDate: '2027-01-10' }),
        TRAVELER,
        [trip('travel-1', 'CONFIRMED')],
        places(0),
      );

      expect(statusText()).toBe(`${SUBSCRIBED_TEXT} See my trips`);
    });

    it('shows the first true line: closed before full', () => {
      render(travel({ startDate: '2027-01-08', endDate: '2027-01-10' }), TRAVELER, [], places(0));

      expect(statusText()).toBe(CLOSED_TEXT);
    });

    it('keeps the button when only the places fail to load', () => {
      create();
      answer(userRequests[0], TRAVELER);
      answer(tripsRequests[0], []);
      fail(placesRequests[0].response$, problem(503));

      expect(text()).toContain('Places left: not available');
      expect(subscribeButton()).not.toBeNull();
    });

    it('shows an error with Retry, and no button, when /me fails; Retry loads everything again', () => {
      create();
      answer(userRequests[0], TRAVELER);
      fail(tripsRequests[0], problem(503, 'Booking is not available.'));
      answer(placesRequests[0].response$, places(4));

      expect(statusText()).toContain('Booking is not available.');
      expect(subscribeButton()).toBeNull();
      const retry = Array.from(
        (fixture.nativeElement as HTMLElement).querySelectorAll('button'),
      ).find((button) => button.textContent?.trim() === 'Retry');
      expect(retry).toBeDefined();

      retry!.click();
      fixture.detectChanges();
      expect(text()).toContain(LOADING_TEXT);
      expect(userRequests).toHaveLength(2);
      expect(tripsRequests).toHaveLength(2);
      expect(placesRequests).toHaveLength(2);

      answer(userRequests[1], TRAVELER);
      answer(tripsRequests[1], []);
      answer(placesRequests[1].response$, places(3));

      expect(text()).toContain('3 of 12 places left');
      expect(text()).not.toContain('Booking is not available.');
      expect(subscribeButton()).not.toBeNull();
    });

    it('shows an error with Retry, and no button, when the current user fails', () => {
      create();
      fail(userRequests[0], problem(0));
      answer(tripsRequests[0], []);
      answer(placesRequests[0].response$, places(4));

      expect(statusText()).toContain('Unable to connect to the server.');
      expect(statusText()).toContain('Retry');
      expect(subscribeButton()).toBeNull();
    });
  });

  describe('subscribing', () => {
    beforeEach(() => {
      render(travel(), TRAVELER, [], places(4));
    });

    it('sends one request for this travel, even on a double click, with the button disabled', () => {
      subscribeButton()!.click();
      subscribeButton()!.click();
      fixture.componentInstance.subscribe();
      fixture.detectChanges();

      expect(subscribeRequests).toHaveLength(1);
      expect(subscribeRequests[0].travelId).toBe('travel-1');
      expect(subscribeButton()?.disabled).toBe(true);
      expect(subscribeButton()?.textContent?.trim()).toBe('Subscribing...');
    });

    it('on 201 shows "subscribed" and loads the places again', () => {
      subscribeButton()!.click();
      fixture.detectChanges();

      answer(subscribeRequests[0].response$, {
        ...trip('travel-1', 'CONFIRMED'),
      } as Booking);

      expect(statusText()).toBe(`${SUBSCRIBED_TEXT} See my trips`);
      expect(placesRequests).toHaveLength(2);
      expect(tripsRequests).toHaveLength(1);

      answer(placesRequests[1].response$, places(3));
      expect(text()).toContain('3 of 12 places left');
    });

    it('on 409 shows the detail only once /me and the places answered again', () => {
      subscribeButton()!.click();
      fixture.detectChanges();

      fail(subscribeRequests[0].response$, problem(409, 'This travel is full (capacity 12).'));
      // Nothing changes on screen until both answers are in.
      expect(text()).not.toContain('This travel is full (capacity 12).');
      expect(subscribeButton()?.disabled).toBe(true);
      expect(tripsRequests).toHaveLength(2);
      expect(placesRequests).toHaveLength(2);

      answer(tripsRequests[1], []);
      expect(subscribeButton()?.disabled).toBe(true);
      answer(placesRequests[1].response$, places(0));

      expect(text()).toContain('This travel is full (capacity 12).');
      expect(statusText()).toBe('This travel is full.');
    });

    it('after a 504, shows "subscribed" when /me then has the booking', () => {
      subscribeButton()!.click();
      fixture.detectChanges();

      fail(subscribeRequests[0].response$, problem(504, 'The gateway waited 5 seconds.'));
      answer(tripsRequests[1], [trip('travel-1', 'CONFIRMED')]);
      answer(placesRequests[1].response$, places(3));

      expect(statusText()).toBe(`${SUBSCRIBED_TEXT} See my trips`);
      expect(text()).not.toContain('The gateway waited 5 seconds.');
    });

    it('after a 504, shows the error and the button again when /me has no booking', () => {
      subscribeButton()!.click();
      fixture.detectChanges();

      fail(subscribeRequests[0].response$, problem(504, 'The gateway waited 5 seconds.'));
      answer(tripsRequests[1], []);
      answer(placesRequests[1].response$, places(4));

      expect(text()).toContain('The gateway waited 5 seconds.');
      expect(subscribeButton()?.disabled).toBe(false);
    });
  });

  it('never shows the previous travel after the travel changes', () => {
    render(travel(), TRAVELER, [trip('travel-1', 'CONFIRMED')], places(4));
    expect(statusText()).toBe(`${SUBSCRIBED_TEXT} See my trips`);

    fixture.componentRef.setInput('travel', travel({ id: 'travel-2', capacity: 30 }));
    fixture.detectChanges();
    expect(text()).toContain(LOADING_TEXT);
    expect(text()).not.toContain(SUBSCRIBED_TEXT);
    expect(placesRequests.at(-1)?.travelId).toBe('travel-2');

    // A late answer for the first travel is dropped.
    const late = placesRequests[0].response$;
    expect(late.observed).toBe(false);

    answer(userRequests.at(-1), TRAVELER);
    answer(tripsRequests.at(-1), [trip('travel-1', 'CONFIRMED')]);
    answer(placesRequests.at(-1)?.response$, places(30, 30, 'travel-2'));

    expect(text()).toContain('30 of 30 places left');
    expect(subscribeButton()).not.toBeNull();
  });
});
