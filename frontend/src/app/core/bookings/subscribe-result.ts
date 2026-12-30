import { HttpErrorResponse } from '@angular/common/http';

/** Shown when finishing a `PENDING` booking gets `PENDING` again. */
export const STILL_PENDING_MESSAGE =
  'Still no answer from the payment service. Try again in a minute.';

/** Fallback when finishing a payment gets no answer and no ProblemDetail. */
export const FINISH_NO_ANSWER_MESSAGE =
  'The payment service did not answer. Nothing has changed: try again in a minute.';

function hasStatus(error: unknown, statuses: readonly number[]): boolean {
  return error instanceof HttpErrorResponse && statuses.includes(error.status);
}

/**
 * 402, 404 or 409 on `POST /api/bookings`: no booking was made, or a `PENDING` one is gone
 * (docs/contracts.md section 4). The page reloads what it shows.
 */
export function notBooked(error: unknown): boolean {
  return hasStatus(error, [402, 404, 409]);
}

/** 0, 503 or 504: no answer. The booking may exist anyway, so `/me` says what happened. */
export function noAnswer(error: unknown): boolean {
  return hasStatus(error, [0, 503, 504]);
}
