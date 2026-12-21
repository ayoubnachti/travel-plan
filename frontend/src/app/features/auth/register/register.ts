import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';

import { submitAuthRequest } from '../../../core/auth/auth-form';
import { AuthService } from '../../../core/auth/auth.service';
import { notBlank } from '../../../core/forms/validators';
import { problemMessage } from '../../../core/http/problem-message';
import { AuthCard } from '../auth-card';
import { AuthField } from '../auth-field';
import { passwordValidators } from '../../users/password.validators';

@Component({
  selector: 'app-register',
  imports: [ReactiveFormsModule, AuthCard, AuthField],
  templateUrl: './register.html',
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

    submitAuthRequest(
      this.authService.register(this.registerForm.getRawValue()),
      this.router,
      this.loading,
      this.errorMessage,
      (error) => this.getErrorMessage(error),
    );
  }

  private getErrorMessage(error: unknown): string {
    const fallback =
      error instanceof HttpErrorResponse && error.status === 409
        ? 'That username or email is already in use.'
        : 'Registration failed. Please try again.';

    return problemMessage(error, fallback);
  }
}
