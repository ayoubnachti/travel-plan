import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { UsersService } from './users.service';
import { CreateUserRequest, UpdateUserRequest, User, UserName, UserPage } from './user.models';

describe('UsersService', () => {
  let service: UsersService;
  let httpTesting: HttpTestingController;

  const user: User = {
    id: 'user-1',
    username: 'john',
    email: 'john@example.com',
    fullName: 'John Doe',
    role: 'TRAVEL_MANAGER',
    createdAt: '2026-12-16T10:00:00Z',
    updatedAt: '2026-12-16T10:00:00Z',
  };

  const userPage: UserPage = {
    content: [user],
    page: 0,
    size: 20,
    totalElements: 1,
    totalPages: 1,
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), UsersService],
    });

    service = TestBed.inject(UsersService);
    httpTesting = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTesting.verify();
  });

  it('should list users with default pagination', () => {
    let result: UserPage | undefined;

    service.list().subscribe((response) => {
      result = response;
    });

    const request = httpTesting.expectOne((req) => req.url === '/api/users');

    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('page')).toBe('0');
    expect(request.request.params.get('size')).toBe('20');
    expect(request.request.params.has('role')).toBe(false);

    request.flush(userPage);

    expect(result).toEqual(userPage);
  });

  it('should list users with role and custom pagination', () => {
    let result: UserPage | undefined;

    service
      .list({
        role: 'TRAVEL_MANAGER',
        page: 2,
        size: 10,
      })
      .subscribe((response) => {
        result = response;
      });

    const request = httpTesting.expectOne((req) => req.url === '/api/users');

    expect(request.request.params.get('role')).toBe('TRAVEL_MANAGER');
    expect(request.request.params.get('page')).toBe('2');
    expect(request.request.params.get('size')).toBe('10');

    request.flush(userPage);

    expect(result).toEqual(userPage);
  });

  describe('listTravelManagers', () => {
    const managerPage = (page: number, totalPages: number, id: string): UserPage => ({
      content: [{ ...user, id, username: id }],
      page,
      size: 100,
      totalElements: totalPages,
      totalPages,
    });

    const expectManagerPage = (page: number) =>
      httpTesting.expectOne(
        (req) =>
          req.url === '/api/users' &&
          req.params.get('role') === 'TRAVEL_MANAGER' &&
          req.params.get('size') === '100' &&
          req.params.get('page') === String(page),
      );

    it('should read one page when every manager fits in it', () => {
      let managers: User[] | undefined;
      service.listTravelManagers().subscribe((response) => (managers = response));

      expectManagerPage(0).flush(managerPage(0, 1, 'manager-1'));

      expect(managers?.map((manager) => manager.id)).toEqual(['manager-1']);
    });

    it('should read every page, in order, when there are more than 100 managers', () => {
      let managers: User[] | undefined;
      service.listTravelManagers().subscribe((response) => (managers = response));

      expectManagerPage(0).flush(managerPage(0, 3, 'manager-1'));
      const second = expectManagerPage(1);
      const third = expectManagerPage(2);
      third.flush(managerPage(2, 3, 'manager-3'));
      second.flush(managerPage(1, 3, 'manager-2'));

      expect(managers?.map((manager) => manager.id)).toEqual([
        'manager-1',
        'manager-2',
        'manager-3',
      ]);
    });
  });

  it('should get a user by ID', () => {
    let result: User | undefined;

    service.get('user-1').subscribe((response) => {
      result = response;
    });

    const request = httpTesting.expectOne('/api/users/user-1');

    expect(request.request.method).toBe('GET');

    request.flush(user);

    expect(result).toEqual(user);
  });

  it('should fetch names for travel manager IDs', () => {
    const names: UserName[] = [
      { id: 'manager-1', fullName: 'Manager One', role: 'TRAVEL_MANAGER' },
      { id: 'manager-2', fullName: 'Manager Two', role: 'TRAVEL_MANAGER' },
    ];

    service.findNames(['manager-1', 'manager-2']).subscribe((response) => {
      expect(response).toEqual(names);
    });

    const request = httpTesting.expectOne((req) => req.url === '/api/users/names');

    expect(request.request.params.getAll('ids')).toEqual(['manager-1', 'manager-2']);
    request.flush(names);
  });

  it('should create a user', () => {
    const body: CreateUserRequest = {
      username: 'john',
      email: 'john@example.com',
      fullName: 'John Doe',
      password: 'secure-password-123',
      role: 'TRAVEL_MANAGER',
    };

    let result: User | undefined;

    service.create(body).subscribe((response) => {
      result = response;
    });

    const request = httpTesting.expectOne('/api/users');

    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);

    request.flush(user, {
      status: 201,
      statusText: 'Created',
    });

    expect(result).toEqual(user);
  });

  it('should update a user', () => {
    const body: UpdateUserRequest = {
      email: 'john.updated@example.com',
      fullName: 'John Updated',
      role: 'ADMIN',
    };

    let result: User | undefined;

    service.update('user-1', body).subscribe((response) => {
      result = response;
    });

    const request = httpTesting.expectOne('/api/users/user-1');

    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual(body);

    request.flush({
      ...user,
      ...body,
    });

    expect(result?.email).toBe(body.email);
    expect(result?.role).toBe('ADMIN');
  });

  it('should delete a user and accept an empty response', () => {
    let completed = false;

    service.delete('user-1').subscribe(() => {
      completed = true;
    });

    const request = httpTesting.expectOne('/api/users/user-1');

    expect(request.request.method).toBe('DELETE');

    request.flush(null, {
      status: 204,
      statusText: 'No Content',
    });

    expect(completed).toBe(true);
  });
});
