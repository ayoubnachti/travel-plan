import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import {
  CreateUserRequest,
  UpdateUserRequest,
  User,
  UserListParams,
  UserPage,
} from './user.models';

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

  get(id: string): Observable<User> {
    return this.http.get<User>(`${this.usersUrl}/${id}`);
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
