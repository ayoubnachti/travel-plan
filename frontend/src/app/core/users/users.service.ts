import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, forkJoin, map, of, switchMap } from 'rxjs';

import {
  CreateUserRequest,
  UpdateUserRequest,
  User,
  UserListParams,
  UserName,
  UserPage,
} from './user.models';

/** `size` limit of GET /api/users (UserController: @Max(100)). */
const MAX_PAGE_SIZE = 100;

@Injectable({
  providedIn: 'root',
})
export class UsersService {
  private readonly http = inject(HttpClient);
  private readonly usersUrl = '/api/users';

  list(params: UserListParams = {}): Observable<UserPage> {
    let httpParams = new HttpParams().set('page', params.page ?? 0).set('size', params.size ?? 20);

    if (params.role) {
      httpParams = httpParams.set('role', params.role);
    }

    return this.http.get<UserPage>(this.usersUrl, {
      params: httpParams,
    });
  }

  /**
   * Every TRAVEL_MANAGER, in username order. The API returns at most 100 users per page, so the
   * other pages are read too when there are more.
   */
  listTravelManagers(): Observable<User[]> {
    const query = { role: 'TRAVEL_MANAGER' as const, size: MAX_PAGE_SIZE };

    return this.list({ ...query, page: 0 }).pipe(
      switchMap((first) => {
        if (first.totalPages <= 1) {
          return of(first.content);
        }
        const otherPages = Array.from({ length: first.totalPages - 1 }, (_, index) =>
          this.list({ ...query, page: index + 1 }),
        );
        return forkJoin(otherPages).pipe(
          map((pages) => [first, ...pages].flatMap((page) => page.content)),
        );
      }),
    );
  }

  get(id: string): Observable<User> {
    return this.http.get<User>(`${this.usersUrl}/${id}`);
  }

  findNames(ids: readonly string[]): Observable<UserName[]> {
    let params = new HttpParams();
    for (const id of ids) {
      params = params.append('ids', id);
    }

    return this.http.get<UserName[]>(`${this.usersUrl}/names`, { params });
  }

  create(request: CreateUserRequest): Observable<User> {
    return this.http.post<User>(this.usersUrl, request);
  }

  update(id: string, request: UpdateUserRequest): Observable<User> {
    return this.http.put<User>(`${this.usersUrl}/${id}`, request);
  }

  delete(id: string): Observable<void> {
    return this.http.delete<void>(`${this.usersUrl}/${id}`);
  }
}
