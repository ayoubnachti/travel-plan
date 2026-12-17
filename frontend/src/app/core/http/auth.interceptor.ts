import {
  HttpErrorResponse,
  HttpEvent,
  HttpHandlerFn,
  HttpInterceptorFn,
  HttpRequest,
} from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { Observable, catchError, switchMap, throwError } from 'rxjs';

import { AuthService } from '../auth/auth.service';

interface Session {
  authService: AuthService;
  router: Router;
}

export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const session: Session = { authService: inject(AuthService), router: inject(Router) };

  const isApiRequest = request.url.startsWith('/api/');
  const isAuthRequest = request.url.startsWith('/api/auth/');

  if (!isApiRequest || isAuthRequest) {
    return next(request);
  }

  const accessToken = session.authService.getAccessToken();

  const authenticatedRequest = accessToken
    ? request.clone({
        setHeaders: {
          Authorization: `Bearer ${accessToken}`,
        },
      })
    : request;

  return next(authenticatedRequest).pipe(
    catchError((error: unknown) =>
      error instanceof HttpErrorResponse && error.status === 401 && accessToken
        ? refreshAndRetry(request, next, error, session)
        : throwError(() => error),
    ),
  );
};

/** Gets a new access token and retries once. If refresh fails, the original 401 is rethrown. */
function refreshAndRetry(
  request: HttpRequest<unknown>,
  next: HttpHandlerFn,
  error: HttpErrorResponse,
  session: Session,
): Observable<HttpEvent<unknown>> {
  return session.authService.refresh().pipe(
    catchError(() => endSession(session, error)),
    switchMap((response) => retryWithNewToken(request, next, response.accessToken, session)),
  );
}

/**
 * Retries the request with the new token. Only a second 401 ends the session. Other errors
 * of the retried request (409, 503...) belong to the page and keep their own ProblemDetail.
 */
function retryWithNewToken(
  request: HttpRequest<unknown>,
  next: HttpHandlerFn,
  accessToken: string,
  session: Session,
): Observable<HttpEvent<unknown>> {
  const retryRequest = request.clone({
    setHeaders: {
      Authorization: `Bearer ${accessToken}`,
    },
  });

  return next(retryRequest).pipe(
    catchError((retryError: unknown) =>
      retryError instanceof HttpErrorResponse && retryError.status === 401
        ? endSession(session, retryError)
        : throwError(() => retryError),
    ),
  );
}

/** The session cannot be saved: drop it, send the user to login, and fail the request. */
function endSession({ authService, router }: Session, error: unknown): Observable<never> {
  authService.clearSession();
  void router.navigate(['/login']);
  return throwError(() => error);
}
