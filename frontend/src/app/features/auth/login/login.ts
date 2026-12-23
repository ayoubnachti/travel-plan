import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';

import { submitAuthRequest } from '../../../core/auth/auth-form';
import { AuthService } from '../../../core/auth/auth.service';
import { isHttpStatus } from '../../../core/http/http-status';
import { problemMessage } from '../../../core/http/problem-message';
import { AuthCard } from '../auth-card';
import { AuthField } from '../auth-field';

@Component({
  selector: 'app-login',
  imports: [ReactiveFormsModule, AuthCard, AuthField],
  templateUrl: './login.html',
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

    submitAuthRequest(
      this.authService.login(this.loginForm.getRawValue()),
      this.router,
      this.loading,
      this.errorMessage,
      (error) => this.getErrorMessage(error),
    );
  }

  private getErrorMessage(error: unknown): string {
    if (isHttpStatus(error, 401)) {
      return problemMessage(error, 'Invalid username or password.');
    }

    return problemMessage(error, 'Login failed. Please try again.');
  }
}
