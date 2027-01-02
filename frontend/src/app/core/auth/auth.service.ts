import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import {
  Observable,
  catchError,
  finalize,
  of,
  shareReplay,
  switchMap,
  tap,
  throwError,
} from 'rxjs';

import { CurrentUser, LoginRequest, RegistrationRequest, TokenResponse } from './auth.models';

@Injectable({
  providedIn: 'root',
})
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly authUrl = '/api/auth';
  private readonly usersUrl = '/api/users';

  private accessToken: string | null = null;
  private currentUser: CurrentUser | null = null;
  private refreshRequest$: Observable<TokenResponse> | null = null;

  login(credentials: LoginRequest): Observable<CurrentUser> {
    return this.authenticate(`${this.authUrl}/login`, credentials);
  }

  register(credentials: RegistrationRequest): Observable<CurrentUser> {
    return this.authenticate(`${this.authUrl}/register`, credentials);
  }

  private authenticate(
    url: string,
    credentials: LoginRequest | RegistrationRequest,
  ): Observable<CurrentUser> {
    return this.http
      .post<TokenResponse>(url, credentials, {
        withCredentials: true,
      })
      .pipe(
        tap((response) => this.setAccessToken(response)),
        switchMap(() => this.fetchCurrentUser()),
        catchError((error: unknown) => {
          this.clearSession();
          return throwError(() => error);
        }),
      );
  }

  refresh(): Observable<TokenResponse> {
    this.refreshRequest$ ??= this.http
      .post<TokenResponse>(
        `${this.authUrl}/refresh`,
        {},
        {
          withCredentials: true,
        },
      )
      .pipe(
        tap((response) => this.setAccessToken(response)),
        catchError((error: unknown) => {
          this.clearSession();
          return throwError(() => error);
        }),
        finalize(() => {
          this.refreshRequest$ = null;
        }),
        shareReplay({ bufferSize: 1, refCount: false }),
      );

    return this.refreshRequest$;
  }

  logout(): Observable<void> {
    return this.http
      .post<void>(
        `${this.authUrl}/logout`,
        {},
        {
          withCredentials: true,
        },
      )
      .pipe(
        catchError(() => of(undefined)),
        tap(() => this.clearSession()),
      );
  }

  /**
   * Deletes the logged-in user's own account (TP-110). The API clears the refresh cookie; on
   * success the session is cleared here too, so the user is logged out. On an error (409) nothing
   * changes and the caller shows the message.
   */
  deleteAccount(): Observable<void> {
    return this.http
      .delete<void>(`${this.usersUrl}/me`, { withCredentials: true })
      .pipe(tap(() => this.clearSession()));
  }

  getCurrentUser(): Observable<CurrentUser> {
    if (this.currentUser) {
      return of(this.currentUser);
    }

    return this.fetchCurrentUser();
  }

  getAccessToken(): string | null {
    return this.accessToken;
  }

  isAuthenticated(): boolean {
    return this.accessToken !== null;
  }

  getCurrentUserSnapshot(): CurrentUser | null {
    return this.currentUser;
  }

  clearSession(): void {
    this.accessToken = null;
    this.currentUser = null;
  }

  private fetchCurrentUser(): Observable<CurrentUser> {
    return this.http.get<CurrentUser>(`${this.usersUrl}/me`).pipe(
      tap((user) => {
        this.currentUser = user;
      }),
    );
  }

  private setAccessToken(response: TokenResponse): void {
    this.accessToken = response.accessToken;
  }
}
