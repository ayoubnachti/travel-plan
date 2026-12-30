import { EMPTY, Observable, defer, expand, map, switchMap, timer } from 'rxjs';

import { Booking } from './booking.models';

/** Wait after each `PENDING` answer before sending the same request again. */
export const CONFIRM_RESEND_DELAY_MS = 3000;

/** At most this many requests after the first one. */
export const CONFIRM_MAX_RESENDS = 5;

export const CONFIRMING_MESSAGE = 'Confirming your payment. This can take a few seconds.';

/** One answer of `POST /api/bookings`. `final` is `true` on the last one. */
export interface ConfirmStep {
  booking: Booking;
  /** No more request comes: the booking is not `PENDING`, or the resends are used up. */
  final: boolean;
}

/**
 * Sends `POST /api/bookings` and, while it answers `PENDING`, the same request again by itself:
 * 3 s after each answer, at most 5 times. A capture can take longer than booking waits, and
 * the request sent again is answered from payment's row once PayPal has answered
 * (docs/payment-api.md).
 *
 * - Each answer is emitted: show the confirming state while `final` is `false`.
 * - Never two requests at once: the next one waits for the previous answer.
 * - An error (0, 402, 404, 409, 503, 504...) stops the resending and goes to the caller.
 * - Unsubscribing (the component is destroyed, the travel changed) stops the wait.
 *
 * @param send the same request each time, e.g. `() => bookings.subscribe(travelId, paymentId)`
 */
export function subscribeAndConfirm(send: () => Observable<Booking>): Observable<ConfirmStep> {
  return defer(send).pipe(
    expand((booking, index) =>
      booking.status === 'PENDING' && index < CONFIRM_MAX_RESENDS
        ? timer(CONFIRM_RESEND_DELAY_MS).pipe(switchMap(send))
        : EMPTY,
    ),
    map((booking, index) => ({
      booking,
      final: booking.status !== 'PENDING' || index >= CONFIRM_MAX_RESENDS,
    })),
  );
}
