import { Subject, Subscription } from 'rxjs';

import { Booking, BookingStatus } from './booking.models';
import {
  CONFIRM_MAX_RESENDS,
  CONFIRM_RESEND_DELAY_MS,
  ConfirmStep,
  subscribeAndConfirm,
} from './confirm-booking';

function booking(status: BookingStatus): Booking {
  return {
    id: 'booking-1',
    travelId: 'travel-1',
    userId: 'traveler-1',
    createdAt: '2027-01-07T12:00:00Z',
    status,
    amountPaid: 0,
    paidWith: null,
    paymentId: 'payment-1',
    cancelledAt: null,
  };
}

describe('subscribeAndConfirm', () => {
  let requests: Subject<Booking>[];
  let steps: ConfirmStep[];
  let errors: unknown[];
  let completed: boolean;
  let subscription: Subscription;

  beforeEach(() => {
    vi.useFakeTimers();
    requests = [];
    steps = [];
    errors = [];
    completed = false;
    subscription = subscribeAndConfirm(() => {
      const response$ = new Subject<Booking>();
      requests.push(response$);
      return response$.asObservable();
    }).subscribe({
      next: (step) => steps.push(step),
      error: (error: unknown) => errors.push(error),
      complete: () => (completed = true),
    });
  });

  afterEach(() => {
    subscription.unsubscribe();
    vi.useRealTimers();
  });

  function answer(status: BookingStatus): void {
    const request = requests.at(-1)!;
    request.next(booking(status));
    request.complete();
  }

  it('sends once, and stops at once on CONFIRMED', () => {
    expect(requests).toHaveLength(1);

    answer('CONFIRMED');

    expect(steps).toEqual([{ booking: booking('CONFIRMED'), final: true }]);
    expect(completed).toBe(true);
    vi.advanceTimersByTime(60_000);
    expect(requests).toHaveLength(1);
  });

  it('sends the same request again 3 s after a PENDING answer, and stops when it is confirmed', () => {
    answer('PENDING');
    expect(steps).toEqual([{ booking: booking('PENDING'), final: false }]);

    vi.advanceTimersByTime(CONFIRM_RESEND_DELAY_MS - 1);
    expect(requests).toHaveLength(1);
    vi.advanceTimersByTime(1);
    expect(requests).toHaveLength(2);

    answer('CONFIRMED');
    expect(steps.map((step) => [step.booking.status, step.final])).toEqual([
      ['PENDING', false],
      ['CONFIRMED', true],
    ]);
    expect(completed).toBe(true);
  });

  it('never sends two at once: the wait starts only after the answer', () => {
    vi.advanceTimersByTime(60_000);
    expect(requests).toHaveLength(1);

    answer('PENDING');
    vi.advanceTimersByTime(CONFIRM_RESEND_DELAY_MS);
    expect(requests).toHaveLength(2);

    // Still no answer to the second one: no third request, however long it takes.
    vi.advanceTimersByTime(60_000);
    expect(requests).toHaveLength(2);
  });

  it('stops after 5 resends that all answer PENDING, the last one final', () => {
    answer('PENDING');
    for (let resend = 1; resend <= CONFIRM_MAX_RESENDS; resend++) {
      vi.advanceTimersByTime(CONFIRM_RESEND_DELAY_MS);
      answer('PENDING');
    }
    vi.advanceTimersByTime(60_000);

    expect(requests).toHaveLength(1 + CONFIRM_MAX_RESENDS);
    expect(steps.map((step) => step.final)).toEqual([false, false, false, false, false, true]);
    expect(steps.at(-1)?.booking.status).toBe('PENDING');
    expect(completed).toBe(true);
  });

  it('passes on an error during the resending and sends nothing more', () => {
    answer('PENDING');
    vi.advanceTimersByTime(CONFIRM_RESEND_DELAY_MS);
    requests[1].error('402');
    vi.advanceTimersByTime(60_000);

    expect(errors).toEqual(['402']);
    expect(requests).toHaveLength(2);
  });

  it('sends nothing more once unsubscribed during the wait', () => {
    answer('PENDING');
    subscription.unsubscribe();
    vi.advanceTimersByTime(60_000);

    expect(requests).toHaveLength(1);
  });
});
