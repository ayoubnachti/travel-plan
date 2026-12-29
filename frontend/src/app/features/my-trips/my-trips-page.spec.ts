import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Subject } from 'rxjs';

import { MyTrip, MyTripTravel } from '../../core/bookings/booking.models';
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

  const bookingsServiceMock = {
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
    expect(paid.querySelector('.trip-amount')?.textContent?.trim()).toBe('Paid €499.00');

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
    expect(cancelled.querySelector('.trip-amount')?.textContent?.trim()).toBe('Paid €120.00');
    expect(button(cancelled, 'Cancel')).toBeUndefined();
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
});
