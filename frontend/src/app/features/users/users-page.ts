import { CommonModule } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { FormBuilder, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';

import { CreateUserRequest, UpdateUserRequest, User, UserRole } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { TravelsService } from '../../core/travels/travels.service';

@Component({
  selector: 'app-users-page',
  imports: [CommonModule, FormsModule, ReactiveFormsModule],
  styleUrl: './users-page.scss',
  templateUrl: './users-page.html',
})
export class UsersPage {
  private readonly usersService = inject(UsersService);
  private readonly travelsService = inject(TravelsService);
  private readonly formBuilder = inject(FormBuilder);

  readonly users = signal<User[]>([]);
  readonly loading = signal(false);
  readonly errorMessage = signal('');
  readonly searchTerm = signal('');
  readonly selectedRole = signal<UserRole | ''>('');
  readonly page = signal(0);
  readonly pageSize = 10;
  readonly totalElements = signal(0);
  readonly totalPages = signal(0);

  readonly showCreateForm = signal(false);
  readonly creating = signal(false);
  readonly createErrorMessage = signal('');

  readonly editingUser = signal<User | null>(null);
  readonly updating = signal(false);
  readonly updateErrorMessage = signal('');

  readonly deletingUser = signal<User | null>(null);
  readonly deleting = signal(false);
  readonly deleteErrorMessage = signal('');

  readonly availableManagers = signal<User[]>([]);
  readonly selectedReplacementManagerId = signal('');
  readonly loadingManagers = signal(false);
  readonly reassigning = signal(false);
  readonly reassignErrorMessage = signal('');
  readonly reassignmentRequired = signal(false);

  readonly editUserForm = this.formBuilder.nonNullable.group({
    username: [{ value: '', disabled: true }],
    email: ['', [Validators.required, Validators.email, Validators.maxLength(254)]],
    fullName: ['', [Validators.required, Validators.maxLength(100)]],
    password: [
      '',
      [
        Validators.minLength(12),
        Validators.maxLength(72),
        (control: { value: string }) =>
          new TextEncoder().encode(control.value).length > 72 ? { maxUtf8Bytes: true } : null,
      ],
    ],
    role: ['TRAVELER' as UserRole, [Validators.required]],
  });

  readonly createUserForm = this.formBuilder.nonNullable.group({
    username: ['', [Validators.required, Validators.pattern(/^[A-Za-z0-9._-]{3,50}$/)]],
    email: ['', [Validators.required, Validators.email, Validators.maxLength(254)]],
    fullName: ['', [Validators.required, Validators.maxLength(100)]],
    password: [
      '',
      [
        Validators.required,
        Validators.minLength(12),
        Validators.maxLength(72),
        (control: { value: string }) =>
          new TextEncoder().encode(control.value).length > 72 ? { maxUtf8Bytes: true } : null,
      ],
    ],
    role: ['TRAVELER' as UserRole, [Validators.required]],
  });

  readonly filteredUsers = computed(() => {
    const term = this.searchTerm().trim().toLowerCase();

    if (!term) {
      return this.users();
    }

    return this.users().filter((user) =>
      [user.username, user.email, user.fullName, user.role].some((value) =>
        value.toLowerCase().includes(term),
      ),
    );
  });

  constructor() {
    this.loadUsers();
  }

  loadUsers(): void {
    this.loading.set(true);
    this.errorMessage.set('');

    this.usersService
      .list({
        page: this.page(),
        size: this.pageSize,
        ...(this.selectedRole() ? { role: this.selectedRole() as UserRole } : {}),
      })
      .subscribe({
        next: (response) => {
          this.users.set(response.content);
          this.totalElements.set(response.totalElements);
          this.totalPages.set(response.totalPages);
          this.loading.set(false);
        },
        error: () => {
          this.errorMessage.set('Unable to load users. Please try again.');
          this.loading.set(false);
        },
      });
  }

  openCreateForm(): void {
    this.createErrorMessage.set('');
    this.createUserForm.reset({
      username: '',
      email: '',
      fullName: '',
      password: '',
      role: 'TRAVELER',
    });
    this.showCreateForm.set(true);
  }

  closeCreateForm(): void {
    if (this.creating()) {
      return;
    }

    this.showCreateForm.set(false);
    this.createErrorMessage.set('');
  }

  createUser(): void {
    if (this.createUserForm.invalid || this.creating()) {
      this.createUserForm.markAllAsTouched();
      return;
    }

    this.creating.set(true);
    this.createErrorMessage.set('');

    const request: CreateUserRequest = this.createUserForm.getRawValue();

    this.usersService.create(request).subscribe({
      next: () => {
        this.showCreateForm.set(false);
        this.createUserForm.reset({
          username: '',
          email: '',
          fullName: '',
          password: '',
          role: 'TRAVELER',
        });
        this.page.set(0);
        this.loadUsers();
      },
      error: (error: unknown) => {
        this.createErrorMessage.set(this.getCreateErrorMessage(error));
        this.creating.set(false);
      },
      complete: () => {
        this.creating.set(false);
      },
    });
  }

  openEditForm(user: User): void {
    this.updateErrorMessage.set('');
    this.editUserForm.reset({
      username: user.username,
      email: user.email,
      fullName: user.fullName,
      password: '',
      role: user.role,
    });
    this.editingUser.set(user);
  }

  closeEditForm(): void {
    if (this.updating()) {
      return;
    }

    this.editingUser.set(null);
    this.updateErrorMessage.set('');
  }

  updateUser(): void {
    const user = this.editingUser();

    if (!user || this.editUserForm.invalid || this.updating()) {
      this.editUserForm.markAllAsTouched();
      return;
    }

    this.updating.set(true);
    this.updateErrorMessage.set('');

    const values = this.editUserForm.getRawValue();
    const request: UpdateUserRequest = {
      email: values.email,
      fullName: values.fullName,
      role: values.role,
      ...(values.password ? { password: values.password } : {}),
    };

    this.usersService.update(user.id, request).subscribe({
      next: () => {
        this.editingUser.set(null);
        this.editUserForm.reset({
          username: '',
          email: '',
          fullName: '',
          password: '',
          role: 'TRAVELER',
        });
        this.loadUsers();
      },
      error: (error: unknown) => {
        this.updateErrorMessage.set(
          this.getCreateErrorMessage(error).replace('create user', 'update user'),
        );
        this.updating.set(false);
      },
      complete: () => {
        this.updating.set(false);
      },
    });
  }

  private getCreateErrorMessage(error: unknown): string {
    if (error instanceof HttpErrorResponse) {
      if (error.status === 0) {
        return 'Unable to connect to the server. Please try again.';
      }

      const detail = error.error?.detail;

      if (typeof detail === 'string' && detail.trim()) {
        return detail;
      }

      if (error.status === 409) {
        return 'Username or email is already in use.';
      }

      if (error.status === 503) {
        return 'User service is temporarily unavailable. Please try again.';
      }
    }

    return 'Unable to create user. Please try again.';
  }

  onRoleChange(role: UserRole | ''): void {
    this.selectedRole.set(role);
    this.page.set(0);
    this.loadUsers();
  }

  previousPage(): void {
    if (this.page() > 0) {
      this.page.update((current) => current - 1);
      this.loadUsers();
    }
  }

  nextPage(): void {
    if (this.page() + 1 < this.totalPages()) {
      this.page.update((current) => current + 1);
      this.loadUsers();
    }
  }

  trackById(_index: number, user: User): string {
    return user.id;
  }

  openDeleteConfirmation(user: User): void {
    if (this.deleting() || this.reassigning()) {
      return;
    }

    this.deleteErrorMessage.set('');
    this.reassignErrorMessage.set('');
    this.availableManagers.set([]);
    this.selectedReplacementManagerId.set('');
    this.reassignmentRequired.set(false);
    this.deletingUser.set(user);
  }

  closeDeleteConfirmation(): void {
    if (this.deleting() || this.reassigning()) {
      return;
    }

    this.deletingUser.set(null);
    this.deleteErrorMessage.set('');
    this.reassignErrorMessage.set('');
    this.availableManagers.set([]);
    this.selectedReplacementManagerId.set('');
    this.reassignmentRequired.set(false);
  }

  deleteUser(): void {
    const user = this.deletingUser();

    if (!user || this.deleting() || this.reassigning()) {
      return;
    }

    this.deleting.set(true);
    this.deleteErrorMessage.set('');
    this.performDelete(user);
  }

  private performDelete(user: User): void {
    this.usersService.delete(user.id).subscribe({
      next: () => {
        this.deletingUser.set(null);
        this.availableManagers.set([]);
        this.selectedReplacementManagerId.set('');
        this.reassignmentRequired.set(false);

        if (this.users().length === 1 && this.page() > 0) {
          this.page.update((current) => current - 1);
        }

        this.loadUsers();
      },
      error: (error: unknown) => {
        if (
          user.role === 'TRAVEL_MANAGER' &&
          error instanceof HttpErrorResponse &&
          error.status === 409
        ) {
          this.loadManagerReassignmentOptions(user);
          return;
        }

        this.deleteErrorMessage.set(this.getDeleteErrorMessage(error));
        this.deleting.set(false);
      },
      complete: () => {
        this.deleting.set(false);
      },
    });
  }

  private loadManagerReassignmentOptions(user: User): void {
    this.travelsService.listByManager(user.id).subscribe({
      next: (travels) => {
        if (travels.length === 0) {
          this.reassignmentRequired.set(false);
          this.deleteErrorMessage.set(
            'The server reported assigned travels, but no travels were returned. Retry after checking the travel records.',
          );
          this.deleting.set(false);
          return;
        }

        this.loadingManagers.set(true);
        this.reassignmentRequired.set(true);

        this.usersService.list({ role: 'TRAVEL_MANAGER', page: 0, size: 100 }).subscribe({
          next: (response) => {
            const managers = response.content.filter((manager) => manager.id !== user.id);

            this.availableManagers.set(managers);

            if (managers.length === 0) {
              this.deleteErrorMessage.set(
                'This manager has assigned travels, but there are no other travel managers available for reassignment.',
              );
            } else {
              this.deleteErrorMessage.set('');
            }
          },
          error: (error: unknown) => {
            this.deleteErrorMessage.set(this.getDeleteErrorMessage(error));
            this.loadingManagers.set(false);
            this.deleting.set(false);
          },
          complete: () => {
            this.loadingManagers.set(false);
            this.deleting.set(false);
          },
        });
      },
      error: (error: unknown) => {
        this.deleteErrorMessage.set(this.getDeleteErrorMessage(error));
        this.deleting.set(false);
      },
    });
  }

  reassignAndDeleteUser(): void {
    const user = this.deletingUser();
    const replacementManagerId = this.selectedReplacementManagerId();

    if (
      !user ||
      user.role !== 'TRAVEL_MANAGER' ||
      !replacementManagerId ||
      this.deleting() ||
      this.reassigning()
    ) {
      return;
    }

    this.reassigning.set(true);
    this.reassignErrorMessage.set('');

    this.travelsService.reassignManager(user.id, replacementManagerId).subscribe({
      next: () => {
        this.reassigning.set(false);
        this.deleting.set(true);
        this.performDelete(user);
      },
      error: (error: unknown) => {
        this.reassignErrorMessage.set(this.getDeleteErrorMessage(error));
        this.reassigning.set(false);
      },
    });
  }

  private getDeleteErrorMessage(error: unknown): string {
    if (error instanceof HttpErrorResponse) {
      if (error.status === 0) {
        return 'Unable to connect to the server. Please try again.';
      }

      const detail = error.error?.detail;

      if (typeof detail === 'string' && detail.trim()) {
        return detail;
      }

      if (error.status === 409) {
        return 'This user cannot be deleted because of existing restrictions.';
      }

      if (error.status === 503) {
        return 'A service is temporarily unavailable. Please try again.';
      }
    }

    return 'Unable to delete user. Please try again.';
  }
}
