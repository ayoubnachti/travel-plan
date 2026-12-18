import { HttpErrorResponse } from '@angular/common/http';

/** True when a failed API call got an HTTP response with this status. */
export function isHttpStatus(error: unknown, status: number): boolean {
  return error instanceof HttpErrorResponse && error.status === status;
}
