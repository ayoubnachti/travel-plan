import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { finalize, map, of, switchMap } from 'rxjs';

import { AuthService } from '../../../core/auth/auth.service';
import { ADMIN_DASHBOARD_ROLES, hasRole } from '../../../core/auth/roles';
import { problemMessage } from '../../../core/http/problem-message';

export const NO_ACCESS_MESSAGE = 'This account has no access to the admin dashboard.';

@Component({
  selector: 'app-login',
  imports: [ReactiveFormsModule],
  templateUrl: './login.html',
  styleUrl: './login.scss',
})
export class Login {
  private readonly formBuilder = inject(FormBuilder);
  private readonly authService = inject(AuthService);
  private readonly router = inject(Router);

  readonly loading = signal(false);
  readonly errorMessage = signal<string | null>(null);

  readonly loginForm = this.formBuilder.nonNullable.group({
    username: ['', [Validators.required]],
    password: ['', [Validators.required]],
  });

  submit(): void {
    if (this.loginForm.invalid || this.loading()) {
      this.loginForm.markAllAsTouched();
      return;
    }

    this.loading.set(true);
    this.errorMessage.set(null);

    this.authService
      .login(this.loginForm.getRawValue())
      .pipe(
        // A valid account without access must not keep a session: logout revokes the
        // refresh cookie on the server and clears the token. Loading stays on until then.
        switchMap((user) =>
          hasRole(user, ADMIN_DASHBOARD_ROLES)
            ? of(true)
            : this.authService.logout().pipe(map(() => false)),
        ),
        finalize(() => this.loading.set(false)),
      )
      .subscribe({
        next: (allowed) => {
          if (allowed) {
            void this.router.navigate(['/users']);
          } else {
            this.errorMessage.set(NO_ACCESS_MESSAGE);
          }
        },
        error: (error: unknown) => {
          this.errorMessage.set(this.getErrorMessage(error));
        },
      });
  }

  private getErrorMessage(error: unknown): string {
    if (error instanceof HttpErrorResponse && error.status === 401) {
      return 'Invalid username or password.';
    }

    return problemMessage(error, 'Login failed. Please try again.');
  }
}
