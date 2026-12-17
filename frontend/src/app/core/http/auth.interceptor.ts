import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, switchMap, throwError } from 'rxjs';

import { AuthService } from '../auth/auth.service';

export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const authService = inject(AuthService);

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
        switchMap((response) => {
          const retryRequest = request.clone({
            setHeaders: {
              Authorization: `Bearer ${response.accessToken}`,
            },
          });

          return next(retryRequest);
        }),
        catchError(() => {
          authService.clearSession();
          return throwError(() => error);
        }),
      );
    }),
  );
};
