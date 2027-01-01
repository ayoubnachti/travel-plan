import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Subject } from 'rxjs';

import { Booking, MyTrip, MyTripTravel } from '../../core/bookings/booking.models';
import { CONFIRMING_MESSAGE } from '../../core/bookings/confirm-booking';
import { STILL_PENDING_MESSAGE } from '../../core/bookings/subscribe-result';
import { AuthService } from '../../core/auth/auth.service';
import { Feedback, FeedbackService, TravelerStats } from '../../core/feedback/feedback.service';
import { BookingsService } from '../../core/bookings/bookings.service';
import { MY_TRIPS_NOW, MyTripsPage } from './my-trips-page';

// "Today" in UTC is 2027-01-10 for every test. 23:30 UTC checks that the UTC date is used.
const NOW = new Date('2027-01-10T23:30:00Z');

function travel(title: string, startDate: string, endDate: string): MyTripTravel {
  return { title, startDate, endDate, managerId: 'manager-1' };
}

function trip(id: string, details: MyTripTravel | null, changes: Partial<MyTrip> = {}): MyTrip {
  return {
    id,
    travelId: `travel-${id}`,
    userId: 'traveler-1',
    createdAt: '2026-12-01T10:00:00Z',
    status: 'CONFIRMED',
    amountPaid: 0,
    paidWith: null,
    paymentId: null,
    cancelledAt: null,
    canCancel: false,
    travel: details,
    ...changes,
  };
}

describe('MyTripsPage', () => {
  let fixture: ComponentFixture<MyTripsPage>;
  let loadRequests: Subject<MyTrip[]>[];
  let removeRequests: { id: string; response$: Subject<void> }[];
  let ratingRequests: {
    travelId: string;
    rating: number;
    comment: string;
    response$: Subject<Feedback>;
  }[];
  let travelerRequests: Subject<TravelerStats>[];
  let finishRequests: {
    travelId: string;
    paymentId: string | undefined;
    response$: Subject<Booking>;
  }[];

  const bookingsServiceMock = {
    subscribe: (travelId: string, paymentId?: string) => {
      const response$ = new Subject<Booking>();
      finishRequests.push({ travelId, paymentId, response$ });
      return response$.asObservable();
    },
    myTrips: () => {
      const response$ = new Subject<MyTrip[]>();
      loadRequests.push(response$);
      return response$.asObservable();
    },
    remove: (id: string) => {
      const response$ = new Subject<void>();
      removeRequests.push({ id, response$ });
      return response$.asObservable();
    },
  };
  const feedbackServiceMock = {
    traveler: () => {
      const response$ = new Subject<TravelerStats>();
      travelerRequests.push(response$);
      return response$.asObservable();
    },
    rate: (travelId: string, rating: number, comment: string) => {
      const response$ = new Subject<Feedback>();
      ratingRequests.push({ travelId, rating, comment, response$ });
      return response$.asObservable();
    },
  };

  beforeEach(async () => {
    loadRequests = [];
    removeRequests = [];
    ratingRequests = [];
    travelerRequests = [];
    finishRequests = [];

    await TestBed.configureTestingModule({
      imports: [MyTripsPage],
      providers: [
        provideRouter([]),
        {
          provide: AuthService,
          useValue: { getCurrentUserSnapshot: () => ({ id: 'traveler-1' }) },
        },
        { provide: BookingsService, useValue: bookingsServiceMock },
        { provide: FeedbackService, useValue: feedbackServiceMock },
        { provide: MY_TRIPS_NOW, useValue: () => NOW },
      ],
    }).compileComponents();
  });

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function render(trips: MyTrip[]): MyTripsPage {
    fixture = TestBed.createComponent(MyTripsPage);
    fixture.detectChanges();
    answerLoad(trips);
    return fixture.componentInstance;
  }

  function answerLoad(trips: MyTrip[]): void {
    const request = loadRequests.at(-1)!;
    request.next(trips);
    request.complete();
    fixture.detectChanges();
  }

  function titles(section: string): string[] {
    return Array.from(
      element().querySelectorAll(`article[data-section="${section}"] .trip-title`),
      (title) => title.textContent!.trim(),
    );
  }

  function card(title: string): HTMLElement {
    const found = Array.from(element().querySelectorAll<HTMLElement>('article')).find(
      (article) => article.querySelector('.trip-title')!.textContent!.trim() === title,
    );
    expect(found).toBeDefined();
    return found!;
  }

  function button(scope: HTMLElement, label: string): HTMLButtonElement | undefined {
    return Array.from(scope.querySelectorAll('button')).find(
      (candidate) => candidate.textContent!.trim() === label,
    );
  }

  function alertText(): string | undefined {
    return element().querySelector('.alert-danger')?.textContent?.trim();
  }

  it('should put each trip in its section, in the right order', () => {
    // The API sends the latest departure first.
    render([
      trip('later', travel('Later', '2027-03-01', '2027-03-05')),
      trip('soon', travel('Soon', '2027-01-20', '2027-01-25'), { canCancel: true }),
      trip('starts-today', travel('Starts today', '2027-01-10', '2027-01-14')),
      trip('under-way', travel('Under way', '2027-01-08', '2027-01-12')),
      trip('ends-today', travel('Ends today', '2027-01-05', '2027-01-10')),
      trip('ended-yesterday', travel('Ended yesterday', '2027-01-03', '2027-01-09')),
      trip('old', travel('Old', '2026-05-01', '2026-05-07')),
      trip('cancelled-later', travel('Cancelled later', '2027-02-01', '2027-02-03'), {
        status: 'CANCELLED',
        cancelledAt: '2027-01-02T08:00:00Z',
      }),
      trip('cancelled-old', travel('Cancelled old', '2026-06-01', '2026-06-03'), {
        status: 'CANCELLED',
        cancelledAt: '2026-05-20T08:00:00Z',
      }),
    ]);

    expect(titles('upcoming')).toEqual([
      'Ends today',
      'Under way',
      'Starts today',
      'Soon',
      'Later',
    ]);
    expect(titles('past')).toEqual(['Ended yesterday', 'Old']);
    expect(titles('cancelled')).toEqual(['Cancelled later', 'Cancelled old']);
  });

  it('should show the title, dates, status and paid amount of a trip', () => {
    render([
      trip('paid', travel('Desert week', '2027-01-20', '2027-01-26'), {
        amountPaid: 499,
        paidWith: 'PAYPAL',
        canCancel: true,
      }),
      trip('pending', travel('Atlas hike', '2027-02-01', '2027-02-03'), { status: 'PENDING' }),
      trip('free', travel('Free walk', '2026-12-01', '2026-12-01')),
      trip('cancelled', travel('Sea trip', '2027-03-01', '2027-03-04'), {
        status: 'CANCELLED',
        amountPaid: 120,
        cancelledAt: '2027-01-05T09:00:00Z',
      }),
    ]);

    const paid = card('Desert week');
    expect(paid.querySelector('.trip-title a')?.getAttribute('href')).toBe('/browse/travel-paid');
    expect(paid.querySelector('.trip-dates')?.textContent).toMatch(
      /Jan 20, 2027\s+–\s+Jan 26, 2027/,
    );
    expect(paid.querySelector('.trip-status')?.textContent?.trim()).toBe('Confirmed');
    expect(paid.querySelector('.trip-amount')?.textContent?.trim()).toBe(
      'Paid €499.00 with PayPal',
    );

    expect(card('Atlas hike').querySelector('.trip-status')?.textContent?.trim()).toBe(
      'Payment pending',
    );

    const free = card('Free walk');
    expect(free.querySelector('.trip-title a')).not.toBeNull();
    expect(free.querySelector('.trip-amount')).toBeNull();

    const cancelled = card('Sea trip');
    expect(cancelled.querySelector('.trip-title a')).toBeNull();
    expect(cancelled.querySelector('.trip-status')?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
      'Cancelled on Jan 5, 2027',
    );
    expect(cancelled.querySelector('.trip-amount')?.textContent?.trim()).toBe(
      'Paid €120.00, refunded',
    );
    expect(button(cancelled, 'Cancel')).toBeUndefined();
  });

  it('should show date-only travel dates on their own day, whatever the time zone', () => {
    // Angular reads "2026-07-10" as local midnight: formatting it in UTC showed Jul 9 east of
    // Greenwich (Casablanca is UTC+1 then). The test can only fail on a machine ahead of UTC.
    render([trip('summer', travel('Summer coast', '2026-07-10', '2026-07-12'))]);

    expect(card('Summer coast').querySelector('.trip-dates')?.textContent).toMatch(
      /Jul 10, 2026\s+–\s+Jul 12, 2026/,
    );
  });

  it('should put a trip without travel details last in Upcoming, with no Cancel button', () => {
    render([
      trip('no-details', null),
      trip('soon', travel('Soon', '2027-01-20', '2027-01-25'), { canCancel: true }),
      trip('cancelled-no-details', null, {
        status: 'CANCELLED',
        cancelledAt: '2027-01-02T08:00:00Z',
      }),
    ]);

    expect(titles('upcoming')).toEqual(['Soon', 'Travel details are not available.']);
    expect(titles('cancelled')).toEqual(['Travel details are not available.']);

    const noDetails = element().querySelectorAll<HTMLElement>(
      'article[data-section="upcoming"]',
    )[1];
    expect(noDetails.querySelector('a')).toBeNull();
    expect(noDetails.querySelector('.trip-dates')).toBeNull();
    expect(noDetails.querySelector('.trip-closed')).toBeNull();
    expect(noDetails.querySelector('button')).toBeNull();
  });

  it('should show one message with a link to Browse when there are no trips at all', () => {
    render([]);

    expect(element().querySelectorAll('h2')).toHaveLength(0);
    expect(element().textContent).toContain('You have no trips yet.');
    expect(element().querySelector('a')?.getAttribute('href')).toBe('/browse');
  });

  it('should say so in one sentence when a section is empty', () => {
    render([trip('old', travel('Old', '2026-05-01', '2026-05-07'))]);

    expect(Array.from(element().querySelectorAll('h2'), (h) => h.textContent!.trim())).toEqual([
      'Upcoming',
      'Past',
      'Cancelled',
    ]);
    expect(element().textContent).toContain('You have no upcoming trips.');
    expect(element().textContent).toContain('You have no cancelled trips.');
    expect(element().textContent).not.toContain('You have no past trips.');
  });

  it('should hide Cancel when canCancel is false and say why', () => {
    render([
      trip('soon', travel('Soon', '2027-01-20', '2027-01-25'), { canCancel: true }),
      trip('close', travel('Close', '2027-01-12', '2027-01-14'), { canCancel: false }),
      trip('starts-today', travel('Starts today', '2027-01-10', '2027-01-14')),
      trip('under-way', travel('Under way', '2027-01-08', '2027-01-12')),
      trip('past', travel('Past', '2026-05-01', '2026-05-07'), { canCancel: false }),
    ]);

    const soon = card('Soon');
    expect(button(soon, 'Cancel')?.getAttribute('aria-label')).toBe('Cancel Soon');
    expect(soon.querySelector('.trip-closed')).toBeNull();

    for (const title of ['Close', 'Starts today']) {
      expect(button(card(title), 'Cancel')).toBeUndefined();
      expect(card(title).querySelector('.trip-closed')?.textContent?.trim()).toBe(
        'Cancelling is closed: fewer than 3 days left.',
      );
    }

    expect(button(card('Under way'), 'Cancel')).toBeUndefined();
    expect(card('Under way').querySelector('.trip-closed')?.textContent?.trim()).toBe(
      'The trip has started.',
    );

    expect(button(card('Past'), 'Cancel')).toBeUndefined();
    expect(card('Past').querySelector('.trip-closed')).toBeNull();
  });

  it('should ask first, cancel once, disable the buttons while it runs, then reload', () => {
    const soon = trip('soon', travel('Soon', '2027-01-20', '2027-01-25'), { canCancel: true });
    const other = trip('other', travel('Other', '2027-02-20', '2027-02-25'), { canCancel: true });
    render([soon, other]);

    button(card('Soon'), 'Cancel')!.click();
    fixture.detectChanges();

    expect(removeRequests).toEqual([]);
    expect(card('Soon').querySelector('.alert-warning')?.textContent).toContain(
      'Cancel your trip "Soon"?',
    );

    // "Keep trip" closes the question without calling the API.
    button(card('Soon'), 'Keep trip')!.click();
    fixture.detectChanges();
    expect(card('Soon').querySelector('.alert-warning')).toBeNull();
    expect(removeRequests).toEqual([]);

    button(card('Soon'), 'Cancel')!.click();
    fixture.detectChanges();
    const confirm = button(card('Soon'), 'Cancel trip')!;
    expect(confirm.getAttribute('aria-label')).toBe('Confirm cancelling Soon');
    confirm.click();
    confirm.click();
    fixture.detectChanges();

    expect(removeRequests.map((request) => request.id)).toEqual(['soon']);
    expect(button(card('Soon'), 'Cancelling...')?.disabled).toBe(true);
    expect(button(card('Soon'), 'Keep trip')?.disabled).toBe(true);
    expect(button(card('Other'), 'Cancel')?.disabled).toBe(true);

    removeRequests[0].response$.next();
    removeRequests[0].response$.complete();
    fixture.detectChanges();

    expect(loadRequests).toHaveLength(2);
    answerLoad([
      { ...soon, status: 'CANCELLED', canCancel: false, cancelledAt: '2027-01-10T23:30:00Z' },
      other,
    ]);

    expect(titles('upcoming')).toEqual(['Other']);
    expect(titles('cancelled')).toEqual(['Soon']);
    expect(button(card('Other'), 'Cancel')?.disabled).toBe(false);
    expect(alertText()).toBeUndefined();
  });

  it("should show a 409's detail and reload the list", () => {
    const soon = trip('soon', travel('Soon', '2027-01-20', '2027-01-25'), { canCancel: true });
    render([soon]);

    button(card('Soon'), 'Cancel')!.click();
    fixture.detectChanges();
    button(card('Soon'), 'Cancel trip')!.click();

    removeRequests[0].response$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'Too late to cancel: fewer than 3 days before departure.' },
      }),
    );
    fixture.detectChanges();

    expect(alertText()).toBe('Too late to cancel: fewer than 3 days before departure.');
    expect(loadRequests).toHaveLength(2);

    answerLoad([{ ...soon, canCancel: false }]);

    expect(alertText()).toBe('Too late to cancel: fewer than 3 days before departure.');
    expect(button(card('Soon'), 'Cancel')).toBeUndefined();
    expect(card('Soon').querySelector('.trip-closed')?.textContent?.trim()).toBe(
      'Cancelling is closed: fewer than 3 days left.',
    );
  });

  it('should show a loading error with Retry', () => {
    fixture = TestBed.createComponent(MyTripsPage);
    fixture.detectChanges();

    expect(element().querySelector('output')?.textContent).toContain('Loading your trips...');

    loadRequests[0].error(
      new HttpErrorResponse({
        status: 503,
        error: { detail: 'The booking service is not available right now.' },
      }),
    );
    fixture.detectChanges();

    expect(alertText()).toContain('The booking service is not available right now.');
    expect(element().querySelectorAll('h2')).toHaveLength(0);

    button(element(), 'Retry')!.click();
    fixture.detectChanges();
    expect(loadRequests).toHaveLength(2);

    answerLoad([trip('soon', travel('Soon', '2027-01-20', '2027-01-25'))]);

    expect(alertText()).toBeUndefined();
    expect(titles('upcoming')).toEqual(['Soon']);
  });

  describe('rating select (shows the value that will be sent)', () => {
    function select(travelId: string): HTMLSelectElement {
      return element().querySelector<HTMLSelectElement>(`#rating-${travelId}`)!;
    }

    function shown(travelId: string): string | undefined {
      const box = select(travelId);
      return box.options[box.selectedIndex]?.textContent?.trim();
    }

    function choose(travelId: string, value: string): void {
      const box = select(travelId);
      box.value = value;
      box.dispatchEvent(new Event('change'));
      fixture.detectChanges();
    }

    it('should show "5 — Excellent" before any change and send 5', () => {
      render([trip('past', travel('Past trip', '2026-12-01', '2026-12-07'))]);

      expect(shown('travel-past')).toBe('5 — Excellent');
      expect(select('travel-past').value).toBe('5');
      expect(
        Array.from(select('travel-past').options)
          .filter((option) => option.selected)
          .map((option) => option.value),
      ).toEqual(['5']);

      button(card('Past trip'), 'Submit rating')!.click();
      expect(ratingRequests.map(({ rating }) => rating)).toEqual([5]);
    });

    it('should show and send 3 after choosing 3', () => {
      render([trip('past', travel('Past trip', '2026-12-01', '2026-12-07'))]);

      choose('travel-past', '3');

      expect(shown('travel-past')).toBe('3 — Average');
      button(card('Past trip'), 'Submit rating')!.click();
      expect(ratingRequests.map(({ rating }) => rating)).toEqual([3]);
    });

    it('should keep a separate rating for each trip', () => {
      render([
        trip('one', travel('Trip one', '2026-11-01', '2026-11-05')),
        trip('two', travel('Trip two', '2026-12-01', '2026-12-07')),
      ]);

      choose('travel-one', '2');

      expect(shown('travel-one')).toBe('2 — Poor');
      expect(shown('travel-two')).toBe('5 — Excellent');

      button(card('Trip two'), 'Submit rating')!.click();
      button(card('Trip one'), 'Submit rating')!.click();
      expect(ratingRequests.map(({ travelId, rating }) => [travelId, rating])).toEqual([
        ['travel-two', 5],
        ['travel-one', 2],
      ]);
    });
  });

  it('should submit a rating and optional comment for a past trip', () => {
    render([trip('past', travel('Past trip', '2026-12-01', '2026-12-07'))]);
    const rating = element().querySelector<HTMLSelectElement>('#rating-travel-past')!;
    rating.value = '4';
    rating.dispatchEvent(new Event('change'));
    const comment = element().querySelector<HTMLTextAreaElement>('#comment-travel-past')!;
    comment.value = 'Lovely guide';
    comment.dispatchEvent(new Event('input'));
    button(card('Past trip'), 'Submit rating')!.click();
    fixture.detectChanges();

    expect(
      ratingRequests.map(({ travelId, rating: score, comment: text }) => [travelId, score, text]),
    ).toEqual([['travel-past', 4, 'Lovely guide']]);
    ratingRequests[0].response$.next({
      id: 'feedback-1',
      travelId: 'travel-past',
      userId: 'traveler-1',
      rating: 4,
      comment: 'Lovely guide',
      createdAt: '2027-01-18T08:00:00Z',
    });
    fixture.detectChanges();
    expect(card('Past trip').textContent).toContain('Your rating: 4 / 5');
    expect(card('Past trip').querySelector('textarea')).toBeNull();
  });

  it('should display the default 5-star rating after submitting without changing the select', () => {
    render([trip('past', travel('Past trip', '2026-12-01', '2026-12-07'))]);

    button(card('Past trip'), 'Submit rating')!.click();
    fixture.detectChanges();

    expect(ratingRequests.map(({ travelId, rating }) => [travelId, rating])).toEqual([
      ['travel-past', 5],
    ]);
    ratingRequests[0].response$.next({
      id: 'feedback-5-star',
      travelId: 'travel-past',
      userId: 'traveler-1',
      rating: 5,
      comment: '',
      createdAt: '2027-01-18T08:00:00Z',
    });
    fixture.detectChanges();

    expect(card('Past trip').textContent?.replace(/\s+/g, ' ').trim()).toContain(
      'Your rating: 5 / 5',
    );
  });

  it('should show the saved rating and comment after a reload', () => {
    render([trip('past', travel('Past trip', '2026-12-01', '2026-12-07'))]);
    travelerRequests[0].next({
      pastTrips: [],
      cancellations: 0,
      feedback: [
        {
          id: 'saved-feedback',
          travelId: 'travel-past',
          userId: 'traveler-1',
          rating: 3,
          comment: 'Good route',
          createdAt: '2027-01-01T00:00:00Z',
        },
      ],
      reports: [],
      preferredPaymentMethod: null,
    });
    fixture.detectChanges();

    const pastTrip = card('Past trip');
    expect(pastTrip.textContent).toContain('Your rating: 3 / 5');
    expect(pastTrip.textContent).toContain('Good route');
    expect(pastTrip.querySelector('textarea')).toBeNull();
    expect(button(pastTrip, 'Submit rating')).toBeUndefined();
  });

  it('should show the API error when a past trip rating is refused', () => {
    render([trip('past', travel('Past trip', '2026-12-01', '2026-12-07'))]);
    button(card('Past trip'), 'Submit rating')!.click();

    ratingRequests[0].response$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'You have already rated this trip.' },
      }),
    );
    fixture.detectChanges();

    expect(card('Past trip').textContent).toContain('You have already rated this trip.');
  });

  describe('payments', () => {
    function pending(
      id: string,
      details: MyTripTravel | null,
      changes: Partial<MyTrip> = {},
    ): MyTrip {
      return trip(id, details, { status: 'PENDING', paymentId: `payment-${id}`, ...changes });
    }

    function finishMessage(): string | undefined {
      return element().querySelector('.finish-message')?.textContent?.trim();
    }

    function answerFinish(booking: Partial<Booking>): void {
      const request = finishRequests.at(-1)!;
      request.response$.next({ ...trip('x', null), ...booking });
      request.response$.complete();
      fixture.detectChanges();
    }

    function failFinish(status: number, detail?: string): void {
      finishRequests
        .at(-1)!
        .response$.error(new HttpErrorResponse({ status, error: detail ? { detail } : null }));
      fixture.detectChanges();
    }

    it('says "with card" for a card payment', () => {
      render([
        trip('card', travel('Card trip', '2027-01-20', '2027-01-26'), {
          amountPaid: 1290,
          paidWith: 'CARD',
        }),
      ]);

      expect(card('Card trip').querySelector('.trip-amount')?.textContent?.trim()).toBe(
        'Paid €1,290.00 with card',
      );
    });

    it('says how much comes back in the cancel question of a paid trip, and nothing for a free one', () => {
      render([
        trip('paid', travel('Paid', '2027-01-20', '2027-01-26'), {
          amountPaid: 1290,
          paidWith: 'PAYPAL',
          canCancel: true,
        }),
        trip('free', travel('Free', '2027-01-21', '2027-01-26'), { canCancel: true }),
      ]);

      button(card('Paid'), 'Cancel')!.click();
      fixture.detectChanges();
      expect(card('Paid').querySelector('.cancel-question')?.textContent?.trim()).toBe(
        'Cancel your trip "Paid"? You will get €1,290.00 back.',
      );

      button(card('Paid'), 'Keep trip')!.click();
      button(card('Free'), 'Cancel')!.click();
      fixture.detectChanges();
      expect(card('Free').querySelector('.cancel-question')?.textContent?.trim()).toBe(
        'Cancel your trip "Free"?',
      );
    });

    it('shows Finish payment next to Cancel on an upcoming PENDING trip, and not on a confirmed one', () => {
      render([
        pending('pending', travel('Pending', '2027-01-20', '2027-01-26'), { canCancel: true }),
        trip('done', travel('Done', '2027-01-21', '2027-01-26'), { canCancel: true }),
      ]);

      const actions = card('Pending').querySelectorAll('button');
      expect(Array.from(actions, (action) => action.textContent!.trim())).toEqual([
        'Finish payment',
        'Cancel',
      ]);
      expect(button(card('Pending'), 'Finish payment')!.getAttribute('aria-label')).toBe(
        'Finish payment for Pending',
      );
      expect(button(card('Done'), 'Finish payment')).toBeUndefined();
    });

    it('shows Finish payment on a PENDING trip that can no longer be cancelled', () => {
      render([pending('late', travel('Late', '2027-01-11', '2027-01-26'))]);

      expect(button(card('Late'), 'Finish payment')).toBeDefined();
      expect(button(card('Late'), 'Cancel')).toBeUndefined();
      expect(card('Late').querySelector('.trip-closed')).not.toBeNull();
    });

    it('shows Finish payment instead of the rating form on a past PENDING trip', () => {
      render([pending('past', travel('Past pending', '2026-12-01', '2026-12-07'))]);

      expect(button(card('Past pending'), 'Finish payment')).toBeDefined();
      expect(button(card('Past pending'), 'Submit rating')).toBeUndefined();
    });

    it('sends the trip own travel and payment once, then reloads on CONFIRMED', () => {
      render([pending('p', travel('Pending', '2027-01-20', '2027-01-26'), { canCancel: true })]);

      button(card('Pending'), 'Finish payment')!.click();
      button(card('Pending'), 'Finish payment')?.click();
      fixture.detectChanges();

      expect(finishRequests).toHaveLength(1);
      expect(finishRequests[0]).toMatchObject({ travelId: 'travel-p', paymentId: 'payment-p' });
      expect(button(card('Pending'), 'Finishing payment...')?.disabled).toBe(true);
      expect(button(card('Pending'), 'Cancel')?.disabled).toBe(true);

      answerFinish({ status: 'CONFIRMED' });

      expect(loadRequests).toHaveLength(2);
      expect(finishMessage()).toBeUndefined();
    });

    describe('while booking answers PENDING (fake timers)', () => {
      beforeEach(() => {
        vi.useFakeTimers();
        render([
          pending('p', travel('Pending', '2027-01-20', '2027-01-26'), { canCancel: true }),
          pending('q', travel('Other', '2027-02-20', '2027-02-26')),
        ]);
        button(card('Pending'), 'Finish payment')!.click();
        answerFinish({ status: 'PENDING' });
      });

      afterEach(() => {
        vi.useRealTimers();
      });

      function confirmingText(): string | undefined {
        return element().querySelector('.finish-status .finish-confirming')?.textContent?.trim();
      }

      it('shows the confirming state with every pay button off, and is confirmed on the 2nd try', () => {
        expect(confirmingText()).toBe(CONFIRMING_MESSAGE);
        expect(element().querySelector('.finish-status')!.getAttribute('aria-live')).toBe('polite');
        expect(element().querySelector('.finish-confirming .spinner-border')).not.toBeNull();
        expect(button(card('Pending'), 'Finishing payment...')?.disabled).toBe(true);
        expect(button(card('Other'), 'Finish payment')?.disabled).toBe(true);
        expect(button(card('Pending'), 'Cancel')?.disabled).toBe(true);

        vi.advanceTimersByTime(2999);
        expect(finishRequests).toHaveLength(1);
        vi.advanceTimersByTime(1);
        expect(finishRequests).toHaveLength(2);
        expect(finishRequests[1]).toMatchObject({ travelId: 'travel-p', paymentId: 'payment-p' });

        answerFinish({ status: 'CONFIRMED' });

        expect(loadRequests).toHaveLength(2);
        expect(confirmingText()).toBeUndefined();
        expect(finishMessage()).toBeUndefined();
      });

      it('says there is still no answer after 5 resends that all answer PENDING, without reloading', () => {
        for (let resend = 1; resend <= 5; resend++) {
          vi.advanceTimersByTime(3000);
          answerFinish({ status: 'PENDING' });
        }
        vi.advanceTimersByTime(60_000);

        expect(finishRequests).toHaveLength(6);
        expect(finishMessage()).toBe(STILL_PENDING_MESSAGE);
        expect(loadRequests).toHaveLength(1);
        expect(confirmingText()).toBeUndefined();
        expect(button(card('Pending'), 'Finish payment')?.disabled).toBe(false);
      });

      it("stops on a 402 during the resending, shows the API's detail and reloads", () => {
        vi.advanceTimersByTime(3000);
        failFinish(402, 'PayPal refused the payment.');
        vi.advanceTimersByTime(60_000);

        expect(finishRequests).toHaveLength(2);
        expect(finishMessage()).toBe('PayPal refused the payment.');
        expect(loadRequests).toHaveLength(2);
        expect(confirmingText()).toBeUndefined();
      });

      it('stops on a 504 during the resending, with a message and nothing changed', () => {
        vi.advanceTimersByTime(3000);
        failFinish(504);
        vi.advanceTimersByTime(60_000);

        expect(finishRequests).toHaveLength(2);
        expect(finishMessage()).toBeTruthy();
        expect(loadRequests).toHaveLength(1);
      });

      it('sends nothing more when the page is destroyed during the wait', () => {
        fixture.destroy();
        vi.advanceTimersByTime(60_000);

        expect(finishRequests).toHaveLength(1);
      });
    });

    it.each([402, 404, 409])("on %i shows the API's detail, then reloads", (status) => {
      render([pending('p', travel('Pending', '2027-01-20', '2027-01-26'))]);
      button(card('Pending'), 'Finish payment')!.click();

      failFinish(status, 'The payment was refused.');
      expect(finishMessage()).toBe('The payment was refused.');
      expect(loadRequests).toHaveLength(2);

      answerLoad([]);
      expect(finishMessage()).toBe('The payment was refused.');
      expect(element().querySelector('.finish-message')?.getAttribute('role')).toBe('alert');
    });

    it.each([0, 503, 504])('on %i shows a message and changes nothing', (status) => {
      render([pending('p', travel('Pending', '2027-01-20', '2027-01-26'))]);
      button(card('Pending'), 'Finish payment')!.click();

      failFinish(status);

      expect(finishMessage()).toBeTruthy();
      expect(loadRequests).toHaveLength(1);
      expect(card('Pending').querySelector('.trip-status')?.textContent?.trim()).toBe(
        'Payment pending',
      );
    });
  });
});
