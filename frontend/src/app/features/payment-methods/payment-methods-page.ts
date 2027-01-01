import { CommonModule } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';

import { notBlank } from '../../core/forms/validators';
import { problemMessage } from '../../core/http/problem-message';
import {
  CreatePaymentMethodRequest,
  PaymentMethod,
  PaymentProvider,
  UpdatePaymentMethodRequest,
} from '../../core/payments/payment.models';
import { PaymentMethodsService } from '../../core/payments/payment-methods.service';
import { PageHeader } from '../../shared/page-header';

@Component({
  selector: 'app-payment-methods-page',
  imports: [CommonModule, PageHeader, ReactiveFormsModule],
  styleUrl: './payment-methods-page.scss',
  templateUrl: './payment-methods-page.html',
})
export class PaymentMethodsPage {
  private readonly paymentMethodsService = inject(PaymentMethodsService);
  private readonly formBuilder = inject(FormBuilder);

  readonly methods = signal<PaymentMethod[]>([]);
  readonly loading = signal(false);
  readonly errorMessage = signal('');

  readonly showCreateForm = signal(false);
  readonly creating = signal(false);
  readonly createErrorMessage = signal('');

  readonly editingMethod = signal<PaymentMethod | null>(null);
  readonly updating = signal(false);
  readonly updateErrorMessage = signal('');

  readonly deletingMethod = signal<PaymentMethod | null>(null);
  readonly deleting = signal(false);
  readonly deleteErrorMessage = signal('');

  readonly createForm = this.formBuilder.nonNullable.group({
    provider: ['STRIPE' as PaymentProvider, [Validators.required]],
    displayName: ['', [notBlank, Validators.maxLength(100)]],
    enabled: [true, [Validators.required]],
  });

  readonly editForm = this.formBuilder.nonNullable.group({
    displayName: ['', [notBlank, Validators.maxLength(100)]],
    enabled: [true, [Validators.required]],
  });

  constructor() {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.errorMessage.set('');

    this.paymentMethodsService.list().subscribe({
      next: (methods) => {
        this.methods.set(methods);
        this.loading.set(false);
      },
      error: (error: unknown) => {
        this.errorMessage.set(problemMessage(error, 'Unable to load payment methods.'));
        this.loading.set(false);
      },
    });
  }

  openCreate(): void {
    this.createErrorMessage.set('');
    this.createForm.reset({
      provider: 'STRIPE',
      displayName: '',
      enabled: true,
    });
    this.showCreateForm.set(true);
  }

  closeCreate(): void {
    if (!this.creating()) {
      this.showCreateForm.set(false);
      this.createErrorMessage.set('');
    }
  }

  create(): void {
    if (this.createForm.invalid || this.creating()) {
      this.createForm.markAllAsTouched();
      return;
    }

    this.creating.set(true);
    this.createErrorMessage.set('');
    const request: CreatePaymentMethodRequest = this.createForm.getRawValue();

    this.paymentMethodsService.create(request).subscribe({
      next: () => {
        this.creating.set(false);
        this.showCreateForm.set(false);
        this.load();
      },
      error: (error: unknown) => {
        this.createErrorMessage.set(problemMessage(error, 'Unable to create payment method.'));
        this.creating.set(false);
      },
    });
  }

  openEdit(method: PaymentMethod): void {
    this.updateErrorMessage.set('');
    this.editForm.reset({
      displayName: method.displayName,
      enabled: method.enabled,
    });
    this.editingMethod.set(method);
  }

  closeEdit(): void {
    if (!this.updating()) {
      this.editingMethod.set(null);
      this.updateErrorMessage.set('');
    }
  }

  update(): void {
    const method = this.editingMethod();
    if (!method || this.editForm.invalid || this.updating()) {
      this.editForm.markAllAsTouched();
      return;
    }

    this.updating.set(true);
    this.updateErrorMessage.set('');
    const request: UpdatePaymentMethodRequest = this.editForm.getRawValue();

    this.paymentMethodsService.update(method.id, request).subscribe({
      next: () => {
        this.updating.set(false);
        this.editingMethod.set(null);
        this.load();
      },
      error: (error: unknown) => {
        this.updateErrorMessage.set(problemMessage(error, 'Unable to update payment method.'));
        this.updating.set(false);
      },
    });
  }

  openDelete(method: PaymentMethod): void {
    this.deleteErrorMessage.set('');
    this.deletingMethod.set(method);
  }

  closeDelete(): void {
    if (!this.deleting()) {
      this.deletingMethod.set(null);
      this.deleteErrorMessage.set('');
    }
  }

  delete(): void {
    const method = this.deletingMethod();
    if (!method || this.deleting()) {
      return;
    }

    this.deleting.set(true);
    this.deleteErrorMessage.set('');

    this.paymentMethodsService.delete(method.id).subscribe({
      next: () => {
        this.deleting.set(false);
        this.deletingMethod.set(null);
        this.load();
      },
      error: (error: unknown) => {
        this.deleteErrorMessage.set(problemMessage(error, 'Unable to delete payment method.'));
        this.deleting.set(false);
      },
    });
  }
}
