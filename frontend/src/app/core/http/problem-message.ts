import { HttpErrorResponse } from '@angular/common/http';

export const CONNECTION_ERROR_MESSAGE = 'Unable to connect to the server. Please try again.';

/**
 * Message to show for a failed API call: the ProblemDetail `detail` (ADR-020) when the
 * API sent one, otherwise the caller's fallback. Status 0 means no response at all.
 */
export function problemMessage(error: unknown, fallback: string): string {
  if (!(error instanceof HttpErrorResponse)) {
    return fallback;
  }

  if (error.status === 0) {
    return CONNECTION_ERROR_MESSAGE;
  }

  const detail: unknown = error.error?.detail;

  return typeof detail === 'string' && detail.trim() ? detail : fallback;
}
