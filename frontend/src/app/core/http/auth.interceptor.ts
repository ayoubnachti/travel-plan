import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { Observable, catchError, switchMap, throwError } from 'rxjs';

import { AuthService } from '../auth/auth.service';

export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const authService = inject(AuthService);
  const router = inject(Router);

  /** The session cannot be saved: drop it, send the user to login, and fail the request. */
  const endSession = (error: unknown): Observable<never> => {
    authService.clearSession();
    void router.navigate(['/login']);
    return throwError(() => error);
  };

  const isApiRequest = request.url.startsWith('/api/');
  const isAuthRequest = request.url.startsWith('/api/auth/');

  if (!isApiRequest || isAuthRequest) {
    return next(request);
  }

  const accessToken = authService.getAccessToken();

  const authenticatedRequest = accessToken
    ? request.clone({
        setHeaders: {
          Authorization: `Bearer ${accessToken}`,
        },
      })
    : request;

  return next(authenticatedRequest).pipe(
    catchError((error: unknown) => {
      if (!(error instanceof HttpErrorResponse) || error.status !== 401 || !accessToken) {
        return throwError(() => error);
      }

      return authService.refresh().pipe(
        catchError(() => endSession(error)),
        switchMap((response) => {
          const retryRequest = request.clone({
            setHeaders: {
              Authorization: `Bearer ${response.accessToken}`,
            },
          });

          // Only a second 401 ends the session. Other errors of the retried request
          // (409, 503...) belong to the page and keep their own ProblemDetail.
          return next(retryRequest).pipe(
            catchError((retryError: unknown) =>
              retryError instanceof HttpErrorResponse && retryError.status === 401
                ? endSession(retryError)
                : throwError(() => retryError),
            ),
          );
        }),
      );
    }),
  );
};
