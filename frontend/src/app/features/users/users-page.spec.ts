import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';

import { ReassignTravelsResponse, Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { CreateUserRequest, UpdateUserRequest, User, UserPage } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { UsersPage } from './users-page';

describe('UsersPage', () => {
  let listCalls: unknown[];
  let listResponse$: Subject<UserPage>;
  let createCalls: CreateUserRequest[];
  let createResponse$: Subject<User>;
  let updateCalls: { id: string; request: UpdateUserRequest }[];
  let updateResponse$: Subject<User>;
  let deleteCalls: string[];
  let deleteResponse$: Subject<void>;
  let managerListResponse$: Subject<User[]>;
  let managerListCalls: number;
  let managerTravelCalls: string[];
  let managerTravelResponse$: Subject<Travel[]>;
  let reassignCalls: { fromManagerId: string; toManagerId: string }[];
  let reassignResponse$: Subject<ReassignTravelsResponse>;

  const users: User[] = [
    {
      id: 'user-1',
      username: 'john',
      email: 'john@example.com',
      fullName: 'John Doe',
      role: 'TRAVEL_MANAGER',
      createdAt: '2026-12-16T10:00:00Z',
      updatedAt: '2026-12-16T10:00:00Z',
    },
    {
      id: 'user-2',
      username: 'alice',
      email: 'alice@example.com',
      fullName: 'Alice Smith',
      role: 'ADMIN',
      createdAt: '2026-12-16T10:00:00Z',
      updatedAt: '2026-12-16T10:00:00Z',
    },
  ];

  const userPage: UserPage = {
    content: users,
    page: 0,
    size: 10,
    totalElements: 25,
    totalPages: 3,
  };

  const usersServiceMock = {
    list: (params: unknown) => {
      listCalls.push(params);
      return listResponse$.asObservable();
    },
    listTravelManagers: () => {
      managerListCalls += 1;
      return managerListResponse$.asObservable();
    },
    create: (request: CreateUserRequest) => {
      createCalls.push(request);
      return createResponse$.asObservable();
    },
    update: (id: string, request: UpdateUserRequest) => {
      updateCalls.push({ id, request });
      return updateResponse$.asObservable();
    },
    delete: (id: string) => {
      deleteCalls.push(id);
      return deleteResponse$.asObservable();
    },
  };

  const travelsServiceMock = {
    listByManager: (managerId: string) => {
      managerTravelCalls.push(managerId);
      return managerTravelResponse$.asObservable();
    },
    reassignManager: (fromManagerId: string, toManagerId: string) => {
      reassignCalls.push({ fromManagerId, toManagerId });
      return reassignResponse$.asObservable();
    },
  };

  beforeEach(async () => {
    listCalls = [];
    listResponse$ = new Subject<UserPage>();
    createCalls = [];
    createResponse$ = new Subject<User>();
    updateCalls = [];
    updateResponse$ = new Subject<User>();
    deleteCalls = [];
    deleteResponse$ = new Subject<void>();

    managerListResponse$ = new Subject<User[]>();
    managerListCalls = 0;
    managerTravelCalls = [];
    managerTravelResponse$ = new Subject<Travel[]>();
    reassignCalls = [];
    reassignResponse$ = new Subject<ReassignTravelsResponse>();

    await TestBed.configureTestingModule({
      imports: [UsersPage],
      providers: [
        { provide: UsersService, useValue: usersServiceMock },
        { provide: TravelsService, useValue: travelsServiceMock },
      ],
    }).compileComponents();
  });

  it('should render the users page and start loading', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Users');
    expect(fixture.nativeElement.textContent).toContain('Loading users...');
    expect(fixture.nativeElement.querySelector('output')?.textContent?.trim()).toBe(
      'Loading users...',
    );
    expect(fixture.nativeElement.querySelector('[role="status"]')).toBeNull();
    expect(fixture.componentInstance.loading()).toBe(true);
    expect(listCalls).toEqual([{ page: 0, size: 10 }]);
  });

  it('should display users after a successful response', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    listResponse$.next(userPage);
    fixture.detectChanges();

    const content = fixture.nativeElement.textContent;

    expect(content).toContain('John Doe');
    expect(content).toContain('john@example.com');
    expect(content).toContain('Alice Smith');
    expect(fixture.componentInstance.loading()).toBe(false);
    expect(fixture.componentInstance.totalElements()).toBe(25);
    expect(fixture.componentInstance.totalPages()).toBe(3);
  });

  it('should filter users locally by username, email and full name', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    listResponse$.next(userPage);

    const component = fixture.componentInstance;

    component.searchTerm.set('alice');
    expect(component.filteredUsers().map((user) => user.id)).toEqual(['user-2']);

    component.searchTerm.set('john@example.com');
    expect(component.filteredUsers().map((user) => user.id)).toEqual(['user-1']);

    component.searchTerm.set('john');
    expect(component.filteredUsers().map((user) => user.id)).toEqual(['user-1']);
  });

  it('should reload from the first page when the role changes', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    listResponse$.next(userPage);

    fixture.componentInstance.page.set(2);
    fixture.componentInstance.onRoleChange('ADMIN');

    expect(fixture.componentInstance.page()).toBe(0);
    expect(listCalls).toEqual([
      { page: 0, size: 10 },
      { page: 0, size: 10, role: 'ADMIN' },
    ]);
  });

  it('should navigate between pages', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    listResponse$.next(userPage);

    fixture.componentInstance.nextPage();

    expect(fixture.componentInstance.page()).toBe(1);
    expect(listCalls[1]).toEqual({ page: 1, size: 10 });

    fixture.componentInstance.previousPage();

    expect(fixture.componentInstance.page()).toBe(0);
    expect(listCalls[2]).toEqual({ page: 0, size: 10 });
  });

  it('should not navigate outside available pages', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    fixture.componentInstance.previousPage();

    expect(listCalls).toHaveLength(1);
    expect(fixture.componentInstance.page()).toBe(0);

    listResponse$.next({
      ...userPage,
      totalPages: 1,
    });

    fixture.componentInstance.nextPage();

    expect(listCalls).toHaveLength(1);
    expect(fixture.componentInstance.page()).toBe(0);
  });

  it('should show an error and allow retry', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    listResponse$.error(
      new HttpErrorResponse({
        status: 503,
        statusText: 'Service Unavailable',
      }),
    );

    fixture.detectChanges();

    expect(fixture.componentInstance.errorMessage()).toContain('Unable to load users');
    expect(fixture.componentInstance.loading()).toBe(false);

    listResponse$ = new Subject<UserPage>();
    fixture.componentInstance.loadUsers();

    expect(listCalls).toHaveLength(2);
    expect(fixture.componentInstance.errorMessage()).toBe('');
    expect(fixture.componentInstance.loading()).toBe(true);
  });

  it('should open and reset the create user form', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.createUserForm.controls.username.setValue('old-user');
    component.openCreateForm();
    fixture.detectChanges();

    expect(component.showCreateForm()).toBe(true);
    expect(component.createUserForm.getRawValue()).toEqual({
      username: '',
      email: '',
      fullName: '',
      password: '',
      role: 'TRAVELER',
    });
    expect(fixture.nativeElement.textContent).toContain('Create user');
  });

  it('should mark invalid create form fields as touched without calling the API', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openCreateForm();
    component.createUser();

    expect(component.createUserForm.invalid).toBe(true);
    expect(component.createUserForm.controls.username.touched).toBe(true);
    expect(component.createUserForm.controls.password.touched).toBe(true);
    expect(createCalls).toHaveLength(0);
  });

  it('should reject passwords exceeding 72 UTF-8 bytes', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.createUserForm.controls.password.setValue('é'.repeat(37));

    expect(component.createUserForm.controls.password.hasError('maxUtf8Bytes')).toBe(true);
  });

  it('should create a user and reload the first page after success', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openCreateForm();
    component.createUserForm.setValue({
      username: 'new.user',
      email: 'new@example.com',
      fullName: 'New User',
      password: 'StrongPassword123',
      role: 'TRAVELER',
    });
    component.page.set(2);

    component.createUser();

    expect(component.creating()).toBe(true);
    expect(createCalls).toEqual([
      {
        username: 'new.user',
        email: 'new@example.com',
        fullName: 'New User',
        password: 'StrongPassword123',
        role: 'TRAVELER',
      },
    ]);

    createResponse$.next({
      ...users[0],
      id: 'user-3',
      username: 'new.user',
      email: 'new@example.com',
      fullName: 'New User',
    });
    createResponse$.complete();

    expect(component.showCreateForm()).toBe(false);
    expect(component.creating()).toBe(false);
    expect(component.page()).toBe(0);
    expect(listCalls).toHaveLength(2);
    expect(listCalls[1]).toEqual({ page: 0, size: 10 });

    listResponse$.next(userPage);
    fixture.detectChanges();

    expect(component.users()).toEqual(users);
  });

  it('should display the API detail when user creation returns 409', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openCreateForm();
    component.createUserForm.setValue({
      username: 'john',
      email: 'john@example.com',
      fullName: 'John Duplicate',
      password: 'StrongPassword123',
      role: 'TRAVELER',
    });

    component.createUser();
    createResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'Username is already in use.' },
      }),
    );
    fixture.detectChanges();

    expect(component.createErrorMessage()).toBe('Username is already in use.');
    expect(component.showCreateForm()).toBe(true);
    expect(component.creating()).toBe(false);
    expect(fixture.nativeElement.textContent).toContain('Username is already in use.');
  });

  it('should open the edit form with the selected user data', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openEditForm(users[0]);
    fixture.detectChanges();

    expect(component.editingUser()).toEqual(users[0]);
    expect(component.editUserForm.getRawValue()).toEqual({
      username: 'john',
      email: 'john@example.com',
      fullName: 'John Doe',
      password: '',
      role: 'TRAVEL_MANAGER',
    });
    expect(component.editUserForm.controls.username.disabled).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('Edit user: john');
  });

  it('should reject an invalid edit form without calling the API', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openEditForm(users[0]);
    component.editUserForm.controls.email.setValue('invalid-email');

    component.updateUser();

    expect(component.editUserForm.invalid).toBe(true);
    expect(component.editUserForm.controls.email.touched).toBe(true);
    expect(updateCalls).toHaveLength(0);
  });

  it('should update a user without sending an empty password', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openEditForm(users[0]);
    component.editUserForm.controls.email.setValue('john.updated@example.com');
    component.editUserForm.controls.fullName.setValue('John Updated');

    component.updateUser();

    expect(component.updating()).toBe(true);
    expect(updateCalls).toEqual([
      {
        id: 'user-1',
        request: {
          email: 'john.updated@example.com',
          fullName: 'John Updated',
          role: 'TRAVEL_MANAGER',
        },
      },
    ]);

    updateResponse$.next({
      ...users[0],
      email: 'john.updated@example.com',
      fullName: 'John Updated',
    });
    updateResponse$.complete();

    expect(component.editingUser()).toBeNull();
    expect(component.updating()).toBe(false);
    expect(listCalls).toHaveLength(2);
  });

  it('should include a new password when updating a user', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openEditForm(users[0]);
    component.editUserForm.controls.password.setValue('NewStrongPassword123');

    component.updateUser();

    expect(updateCalls[0]).toEqual({
      id: 'user-1',
      request: {
        email: 'john@example.com',
        fullName: 'John Doe',
        role: 'TRAVEL_MANAGER',
        password: 'NewStrongPassword123',
      },
    });
  });

  it('should display the API detail when user update returns 409', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openEditForm(users[0]);
    component.updateUser();

    updateResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'This manager still has assigned travels.' },
      }),
    );
    fixture.detectChanges();

    expect(component.updateErrorMessage()).toBe('This manager still has assigned travels.');
    expect(component.editingUser()).toEqual(users[0]);
    expect(component.updating()).toBe(false);
    expect(fixture.nativeElement.textContent).toContain('This manager still has assigned travels.');
  });

  it('should show the update fallback, not a username message, on 409 without detail', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openEditForm(users[0]);
    component.updateUser();

    updateResponse$.error(new HttpErrorResponse({ status: 409, error: null }));
    fixture.detectChanges();

    expect(component.updateErrorMessage()).toBe('Unable to update user. Please try again.');
    expect(fixture.nativeElement.textContent).not.toContain('already in use');
  });

  it('should apply the shared password rules to the edit form', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const password = fixture.componentInstance.editUserForm.controls.password;

    password.setValue('');
    expect(password.valid).toBe(true);

    password.setValue('short');
    expect(password.hasError('minlength')).toBe(true);

    password.setValue('é'.repeat(37));
    expect(password.hasError('maxUtf8Bytes')).toBe(true);
  });

  it('should show the delete fallback when the error has no detail', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();
    listResponse$.next(userPage);

    const component = fixture.componentInstance;
    const traveler = users.find((user) => user.role === 'TRAVELER') ?? users[0];
    component.openDeleteConfirmation(traveler);
    component.deleteUser();

    deleteResponse$.error(new HttpErrorResponse({ status: 500 }));
    fixture.detectChanges();

    expect(component.deleteErrorMessage()).toBe('Unable to delete user. Please try again.');
    expect(component.deleting()).toBe(false);
    expect(fixture.nativeElement.querySelector('.alert-danger')?.textContent).toContain(
      'Unable to delete user.',
    );
  });

  it('should not call the delete API before confirmation', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    listResponse$.next(userPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;

    component.openDeleteConfirmation(users[0]);

    expect(component.deletingUser()).toEqual(users[0]);
    expect(deleteCalls).toHaveLength(0);
  });

  it('should display the delete confirmation for the selected user', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    listResponse$.next(userPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openDeleteConfirmation(users[0]);
    fixture.detectChanges();

    const content = fixture.nativeElement.textContent;

    expect(content).toContain('Confirm user deletion');
    expect(content).toContain('John Doe');
    expect(content).toContain('john');
    expect(content).toContain('Confirm deletion');
    expect(deleteCalls).toHaveLength(0);
  });

  it('should close the delete confirmation without calling the API', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    listResponse$.next(userPage);

    const component = fixture.componentInstance;
    component.openDeleteConfirmation(users[0]);
    fixture.detectChanges();

    component.closeDeleteConfirmation();
    fixture.detectChanges();

    expect(component.deletingUser()).toBeNull();
    expect(component.deleteErrorMessage()).toBe('');
    expect(deleteCalls).toHaveLength(0);
    expect(fixture.nativeElement.textContent).not.toContain('Confirm user deletion');
  });

  it('should delete the selected user after confirmation and reload the list', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    listResponse$.next(userPage);

    const component = fixture.componentInstance;
    component.openDeleteConfirmation(users[0]);
    component.deleteUser();

    expect(deleteCalls).toEqual(['user-1']);
    expect(component.deleting()).toBe(true);

    deleteResponse$.next();
    deleteResponse$.complete();

    expect(component.deletingUser()).toBeNull();
    expect(component.deleting()).toBe(false);
    expect(listCalls).toHaveLength(2);

    listResponse$.next(userPage);
    fixture.detectChanges();

    expect(component.users()).toEqual(users);
  });

  it('should load replacement managers when deleting a manager with assigned travels returns 409', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openDeleteConfirmation(users[0]);
    component.deleteUser();

    deleteResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'This manager has assigned travels.' },
      }),
    );

    expect(managerTravelCalls).toEqual(['user-1']);

    managerTravelResponse$.next([{} as Travel]);
    fixture.detectChanges();

    expect(managerListCalls).toBe(1);
    expect(
      Array.from(fixture.nativeElement.querySelectorAll('output') as NodeListOf<HTMLElement>).map(
        (output) => output.textContent?.trim(),
      ),
    ).toContain('Loading available travel managers...');

    const replacementManager: User = {
      ...users[0],
      id: 'user-3',
      username: 'jane',
      email: 'jane@example.com',
      fullName: 'Jane Manager',
    };

    managerListResponse$.next([users[0], replacementManager]);

    managerListResponse$.complete();

    expect(component.availableManagers()).toEqual([replacementManager]);
    expect(component.selectedReplacementManagerId()).toBe('');
    expect(component.loadingManagers()).toBe(false);
    expect(component.deleting()).toBe(false);
    expect(component.deleteErrorMessage()).toBe('');
  });

  it('should reassign a manager travels and delete the manager after success', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    const replacementManager: User = {
      ...users[0],
      id: 'user-3',
      username: 'jane',
      email: 'jane@example.com',
      fullName: 'Jane Manager',
    };

    component.openDeleteConfirmation(users[0]);
    component.deleteUser();

    // First deletion fails because the manager has assigned travels.
    deleteResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'This manager has assigned travels.' },
      }),
    );

    managerTravelResponse$.next([{} as Travel]);
    managerTravelResponse$.complete();

    managerListResponse$.next([users[0], replacementManager]);
    managerListResponse$.complete();

    component.selectedReplacementManagerId.set('user-3');

    // The retry must use a fresh Subject because the first one already errored.
    deleteResponse$ = new Subject<void>();

    component.reassignAndDeleteUser();

    expect(reassignCalls).toEqual([
      {
        fromManagerId: 'user-1',
        toManagerId: 'user-3',
      },
    ]);
    expect(component.reassigning()).toBe(true);

    reassignResponse$.next({ reassigned: 1 });

    expect(component.reassigning()).toBe(false);
    expect(deleteCalls).toEqual(['user-1', 'user-1']);
    expect(component.deleting()).toBe(true);

    deleteResponse$.next();
    deleteResponse$.complete();

    expect(component.deletingUser()).toBeNull();
    expect(component.deleting()).toBe(false);
    // The first load and the reload after the delete; managers come from listTravelManagers().
    expect(listCalls).toHaveLength(2);
    expect(managerListCalls).toBe(1);
  });

  it('should show a fallback message when the server is unreachable', () => {
    const fixture = TestBed.createComponent(UsersPage);
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openCreateForm();
    component.createUserForm.setValue({
      username: 'new.user',
      email: 'new@example.com',
      fullName: 'New User',
      password: 'StrongPassword123',
      role: 'TRAVELER',
    });

    component.createUser();
    createResponse$.error(new HttpErrorResponse({ status: 0 }));

    expect(component.createErrorMessage()).toContain('Unable to connect to the server');
    expect(component.creating()).toBe(false);
  });

  describe('as seen by the admin', () => {
    let fixture: ComponentFixture<UsersPage>;

    // Real texts from the user and travel services.
    const managerHasTravels = new HttpErrorResponse({
      status: 409,
      error: {
        detail:
          "This TRAVEL_MANAGER can't be deleted: they manage 2 travel(s). Reassign them first with POST /api/travels/reassign.",
      },
    });
    const travelServiceDown = new HttpErrorResponse({
      status: 503,
      error: {
        detail: 'The travel service is not available right now. Try again in a few seconds.',
      },
    });
    const replacementManager: User = {
      ...users[0],
      id: 'user-3',
      username: 'jane',
      email: 'jane@example.com',
      fullName: 'Jane Manager',
    };

    function element(): HTMLElement {
      return fixture.nativeElement as HTMLElement;
    }

    function render(page: UserPage = userPage): void {
      fixture = TestBed.createComponent(UsersPage);
      fixture.detectChanges();
      listResponse$.next(page);
      fixture.detectChanges();
    }

    function click(target: HTMLElement | undefined | null): void {
      if (!target) {
        throw new Error('Element not rendered');
      }
      target.click();
      fixture.detectChanges();
    }

    function button(label: string, root: ParentNode = element()): HTMLButtonElement | undefined {
      return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
        (candidate) =>
          candidate.textContent?.trim() === label || candidate.getAttribute('aria-label') === label,
      );
    }

    function rowButton(username: string, label: string): HTMLButtonElement | undefined {
      const row = Array.from(element().querySelectorAll('tbody tr')).find((candidate) =>
        candidate.textContent?.includes(username),
      );
      return row ? button(label, row) : undefined;
    }

    function confirmation(): HTMLElement | null {
      return element().querySelector('.alert-warning');
    }

    function dangerAlerts(): string[] {
      return Array.from(element().querySelectorAll('.alert-danger')).map(
        (alert) => alert.textContent?.trim() ?? '',
      );
    }

    function type(selector: string, value: string): void {
      const input = element().querySelector<HTMLInputElement | HTMLSelectElement>(selector)!;
      input.value = value;
      input.dispatchEvent(new Event(input instanceof HTMLSelectElement ? 'change' : 'input'));
      fixture.detectChanges();
    }

    /** Deletes john (TRAVEL_MANAGER) and makes the API answer "manager still has travels". */
    function deleteManagerWithTravels(): void {
      render();
      click(rowButton('john', 'Delete'));
      click(button('Confirm deletion'));
      deleteResponse$.error(managerHasTravels);
      fixture.detectChanges();
    }

    it('should clear the create error when the form is cancelled and opened again', () => {
      render();
      click(element().querySelector<HTMLButtonElement>('[aria-controls="create-user-form"]'));
      type('#create-username', 'new.user');
      type('#create-email', 'new.user@example.com');
      type('#create-full-name', 'New User');
      type('#create-password', 'StrongPassword123');
      click(element().querySelector<HTMLButtonElement>('#create-user-form button[type="submit"]'));
      createResponse$.error(new HttpErrorResponse({ status: 500 }));
      fixture.detectChanges();

      expect(dangerAlerts()).toEqual(['Unable to create user. Please try again.']);

      click(button('Cancel'));

      expect(element().querySelector('#create-user-form')).toBeNull();
      expect(dangerAlerts()).toEqual([]);

      click(element().querySelector<HTMLButtonElement>('[aria-controls="create-user-form"]'));

      expect(element().querySelector('#create-user-form')).toBeTruthy();
      expect(dangerAlerts()).toEqual([]);
    });

    it('should close the edit form with its close button', () => {
      render();
      click(rowButton('alice', 'Edit'));

      expect(element().querySelector('#edit-user-title')?.textContent).toContain('alice');

      click(button('Close edit user form'));

      expect(element().querySelector('#edit-user-title')).toBeNull();
      expect(updateCalls).toEqual([]);
    });

    it('should go back one page after deleting the last user of a page', () => {
      render();
      click(button('Next'));
      listResponse$.next({
        content: [users[1]],
        page: 1,
        size: 10,
        totalElements: 11,
        totalPages: 2,
      });
      fixture.detectChanges();

      expect(element().textContent).toContain('Page 2 of 2');

      click(rowButton('alice', 'Delete'));
      expect(confirmation()?.textContent).toContain('Alice Smith');
      click(button('Confirm deletion'));
      deleteResponse$.next();
      deleteResponse$.complete();
      fixture.detectChanges();

      expect(deleteCalls).toEqual(['user-2']);
      expect(listCalls.at(-1)).toEqual({ page: 0, size: 10 });

      listResponse$.next(userPage);
      fixture.detectChanges();

      expect(confirmation()).toBeNull();
      expect(element().textContent).toContain('Page 1 of 3');
    });

    it('should explain when the server reports travels but none are returned', () => {
      deleteManagerWithTravels();
      managerTravelResponse$.next([]);
      fixture.detectChanges();

      expect(dangerAlerts()).toEqual([
        'The server reported assigned travels, but no travels were returned. Retry after checking the travel records.',
      ]);
      expect(button('Confirm deletion')?.disabled).toBe(false);
      expect(button('Reassign and delete')).toBeUndefined();
    });

    it('should explain when there is no other manager to take the travels', () => {
      deleteManagerWithTravels();
      managerTravelResponse$.next([{} as Travel]);
      managerListResponse$.next([users[0]]);
      managerListResponse$.complete();
      fixture.detectChanges();

      expect(dangerAlerts()).toEqual([
        'This manager has assigned travels, but there are no other travel managers available for reassignment.',
      ]);
      expect(button('Reassign and delete')).toBeUndefined();
      expect(button('Confirm deletion')).toBeUndefined();
      expect(button('Cancel', confirmation()!)?.disabled).toBe(false);
    });

    it('should show the error when the replacement managers cannot be loaded', () => {
      deleteManagerWithTravels();
      managerTravelResponse$.next([{} as Travel]);
      managerListResponse$.error(
        new HttpErrorResponse({
          status: 503,
          error: {
            detail: 'The user service is not available right now. Try again in a few seconds.',
          },
        }),
      );
      fixture.detectChanges();

      expect(dangerAlerts()).toEqual([
        'The user service is not available right now. Try again in a few seconds.',
      ]);
      expect(element().textContent).not.toContain('Loading available travel managers...');
      expect(button('Cancel', confirmation()!)?.disabled).toBe(false);
    });

    it("should show the error when the manager's travels cannot be checked", () => {
      deleteManagerWithTravels();
      managerTravelResponse$.error(travelServiceDown);
      fixture.detectChanges();

      expect(dangerAlerts()).toEqual([
        'The travel service is not available right now. Try again in a few seconds.',
      ]);
      expect(listCalls).toHaveLength(1);
      expect(button('Confirm deletion')?.disabled).toBe(false);
    });

    it('should give the users table explicit roles and label each data cell (TP-129)', () => {
      render();

      const table = element().querySelector('table')!;
      expect(table.getAttribute('role')).toBe('table');
      expect(table.classList).toContain('data-table--stack');
      const firstRow = element().querySelector('tbody tr')!;
      const cells = Array.from(firstRow.querySelectorAll('td'));
      expect(cells.map((cell) => cell.getAttribute('role'))).toEqual(Array(5).fill('cell'));
      expect(cells.map((cell) => cell.getAttribute('data-label'))).toEqual([
        null,
        'Email',
        'Role',
        'Created',
        null,
      ]);
    });

    it('should keep one full-width empty row when no user matches (TP-129)', () => {
      render({ ...userPage, content: [], totalElements: 0 });

      const cell = element().querySelector('tbody tr td')!;
      expect(cell.textContent?.trim()).toBe('No users found.');
      expect(cell.getAttribute('colspan')).toBe('5');
      expect(cell.classList).toContain('cell-empty');
    });

    it('should make "Reassign and delete" a filled danger button and show the chosen manager (TP-129)', async () => {
      deleteManagerWithTravels();
      managerTravelResponse$.next([{} as Travel]);
      managerListResponse$.next([users[0], replacementManager]);
      managerListResponse$.complete();
      fixture.detectChanges();
      // ngModel writes the select's value in a microtask after change detection.
      await fixture.whenStable();

      const reassign = button('Reassign and delete')!;
      expect(reassign.classList).toContain('btn-danger');
      expect(button('Cancel', confirmation()!)?.classList).toContain('btn-outline-secondary');
      expect(confirmation()?.classList).toContain('confirm-panel');

      const picker = element().querySelector<HTMLSelectElement>('#replacement-manager')!;
      expect(picker.options[picker.selectedIndex]?.textContent?.trim()).toBe(
        'Select a travel manager',
      );
      type('#replacement-manager', 'user-3');
      await fixture.whenStable();
      expect(picker.value).toBe('user-3');
      expect(picker.options[picker.selectedIndex]?.textContent?.trim()).toBe('Jane Manager (jane)');

      click(reassign);
      expect(reassignCalls).toEqual([{ fromManagerId: 'user-1', toManagerId: 'user-3' }]);
    });

    it('should show a reassign error and let the admin try again', () => {
      deleteManagerWithTravels();
      managerTravelResponse$.next([{} as Travel]);
      managerListResponse$.next([users[0], replacementManager]);
      managerListResponse$.complete();
      fixture.detectChanges();

      expect(button('Reassign and delete')?.disabled).toBe(true);

      type('#replacement-manager', 'user-3');
      click(button('Reassign and delete'));

      expect(reassignCalls).toEqual([{ fromManagerId: 'user-1', toManagerId: 'user-3' }]);
      expect(button('Reassigning...')?.disabled).toBe(true);

      reassignResponse$.error(
        new HttpErrorResponse({
          status: 409,
          error: { detail: "User 'user-3' is not a TRAVEL_MANAGER." },
        }),
      );
      fixture.detectChanges();

      expect(dangerAlerts()).toEqual(["User 'user-3' is not a TRAVEL_MANAGER."]);
      expect(button('Reassign and delete')?.disabled).toBe(false);
      expect(deleteCalls).toEqual(['user-1']);
    });
  });
});
