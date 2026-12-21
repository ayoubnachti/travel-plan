import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

import { AuthService } from '../../../core/auth/auth.service';
import { homePathForRole } from '../../../core/auth/roles';
import { notBlank } from '../../../core/forms/validators';
import { problemMessage } from '../../../core/http/problem-message';
import { passwordValidators } from '../../users/password.validators';

@Component({
  selector: 'app-register',
  imports: [ReactiveFormsModule, RouterLink],
  templateUrl: './register.html',
  styleUrl: './register.scss',
})
export class Register {
  private readonly formBuilder = inject(FormBuilder);
  private readonly authService = inject(AuthService);
  private readonly router = inject(Router);

  readonly loading = signal(false);
  readonly errorMessage = signal<string | null>(null);

  readonly registerForm = this.formBuilder.nonNullable.group({
    username: [
      '',
      [
        Validators.required,
        Validators.minLength(3),
        Validators.maxLength(50),
        Validators.pattern(/^[A-Za-z0-9._-]+$/),
      ],
    ],
    email: ['', [Validators.required, Validators.email, Validators.maxLength(254)]],
    fullName: ['', [notBlank, Validators.maxLength(100)]],
    password: ['', [Validators.required, ...passwordValidators]],
  });

  submit(): void {
    if (this.registerForm.invalid || this.loading()) {
      this.registerForm.markAllAsTouched();
      return;
    }

    this.loading.set(true);
    this.errorMessage.set(null);

    this.authService.register(this.registerForm.getRawValue()).subscribe({
      next: (user) => {
        this.loading.set(false);
        void this.router.navigate([homePathForRole(user.role)]);
      },
      error: (error: unknown) => {
        this.errorMessage.set(this.getErrorMessage(error));
        this.loading.set(false);
      },
    });
  }

  private getErrorMessage(error: unknown): string {
    const fallback =
      error instanceof HttpErrorResponse && error.status === 409
        ? 'That username or email is already in use.'
        : 'Registration failed. Please try again.';

    return problemMessage(error, fallback);
  }
}
