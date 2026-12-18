import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';
import type { Mock } from 'vitest';

import { PaymentMethodsService } from '../../core/payments/payment-methods.service';
import { PaymentMethod } from '../../core/payments/payment.models';
import { PaymentMethodsPage } from './payment-methods-page';

describe('PaymentMethodsPage', () => {
  let fixture: ComponentFixture<PaymentMethodsPage>;
  let listResponse$: Subject<PaymentMethod[]>;
  let createResponse$: Subject<PaymentMethod>;
  let updateResponse$: Subject<PaymentMethod>;
  let deleteResponse$: Subject<void>;
  let createSpy: Mock<PaymentMethodsService['create']>;
  let updateSpy: Mock<PaymentMethodsService['update']>;

  const method: PaymentMethod = {
    id: 'payment-1',
    provider: 'PAYPAL',
    displayName: 'PayPal',
    available: true,
    enabled: true,
    createdAt: '2026-12-17T12:00:00Z',
    updatedAt: '2026-12-17T12:00:00Z',
  };

  beforeEach(async () => {
    listResponse$ = new Subject<PaymentMethod[]>();
    createResponse$ = new Subject<PaymentMethod>();
    updateResponse$ = new Subject<PaymentMethod>();
    deleteResponse$ = new Subject<void>();
    createSpy = vi.fn<PaymentMethodsService['create']>(() => createResponse$.asObservable());
    updateSpy = vi.fn<PaymentMethodsService['update']>(() => updateResponse$.asObservable());

    await TestBed.configureTestingModule({
      imports: [PaymentMethodsPage],
      providers: [
        {
          provide: PaymentMethodsService,
          useValue: {
            list: () => listResponse$.asObservable(),
            create: createSpy,
            update: updateSpy,
            delete: () => deleteResponse$.asObservable(),
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(PaymentMethodsPage);
  });

  it('should render the payment methods list', () => {
    fixture.detectChanges();
    listResponse$.next([method]);
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('PayPal');
  });

  it('should render an empty state', () => {
    fixture.detectChanges();
    listResponse$.next([]);
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('No payment methods found.');
  });

  it('should create a payment method', () => {
    fixture.detectChanges();
    listResponse$.next([]);

    const page = fixture.componentInstance;
    page.openCreate();
    page.createForm.setValue({
      provider: 'PAYPAL',
      displayName: 'PayPal',
      enabled: true,
    });
    fixture.detectChanges();

    page.create();
    createResponse$.next(method);

    expect(page.showCreateForm()).toBe(false);
  });

  it('should display a ProblemDetail conflict on create', () => {
    fixture.detectChanges();
    listResponse$.next([]);
    const page = fixture.componentInstance;

    page.openCreate();
    page.createForm.setValue({
      provider: 'PAYPAL',
      displayName: 'PayPal',
      enabled: true,
    });
    page.create();
    createResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'A PAYPAL payment method already exists.' },
      }),
    );

    expect(page.createErrorMessage()).toContain('PAYPAL');
  });

  it('should open edit and delete confirmations', () => {
    fixture.detectChanges();
    listResponse$.next([method]);
    const page = fixture.componentInstance;

    page.openEdit(method);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Edit PAYPAL');

    page.closeEdit();
    page.openDelete(method);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Confirm deletion');
  });

  it('should display delete 409 conflict', () => {
    fixture.detectChanges();
    listResponse$.next([method]);
    const page = fixture.componentInstance;
    page.openDelete(method);

    page.delete();
    deleteResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'This payment method is in use and cannot be deleted.' },
      }),
    );

    expect(page.deleteErrorMessage()).toContain('cannot be deleted');
  });

  it('should display list loading failure', () => {
    fixture.detectChanges();
    listResponse$.error(
      new HttpErrorResponse({
        status: 503,
        error: { detail: 'Payment service unavailable.' },
      }),
    );
    fixture.detectChanges();

    expect(fixture.componentInstance.errorMessage()).toBe('Payment service unavailable.');
  });

  it('should validate create form fields', () => {
    fixture.detectChanges();
    const page = fixture.componentInstance;
    page.openCreate();
    page.createForm.setValue({
      provider: 'STRIPE',
      displayName: '',
      enabled: true,
    });

    page.create();

    expect(page.createForm.invalid).toBe(true);
  });

  it('should close create form', () => {
    fixture.detectChanges();
    const page = fixture.componentInstance;
    page.openCreate();
    page.closeCreate();

    expect(page.showCreateForm()).toBe(false);
  });

  it('should update a payment method', () => {
    fixture.detectChanges();
    listResponse$.next([method]);
    const page = fixture.componentInstance;
    page.openEdit(method);
    page.editForm.setValue({
      displayName: 'PayPal EU',
      enabled: false,
    });

    page.update();
    updateResponse$.next({ ...method, displayName: 'PayPal EU', enabled: false });

    expect(page.editingMethod()).toBeNull();
  });

  it('should display update ProblemDetail conflict', () => {
    fixture.detectChanges();
    listResponse$.next([method]);
    const page = fixture.componentInstance;
    page.openEdit(method);

    page.update();
    updateResponse$.error(
      new HttpErrorResponse({
        status: 404,
        error: { detail: 'Payment method was not found.' },
      }),
    );

    expect(page.updateErrorMessage()).toContain('not found');
  });

  it('should validate edit form fields', () => {
    fixture.detectChanges();
    const page = fixture.componentInstance;
    page.openEdit(method);
    page.editForm.setValue({
      displayName: '',
      enabled: false,
    });

    page.update();

    expect(page.editForm.invalid).toBe(true);
  });

  it('should close edit and delete confirmations', () => {
    fixture.detectChanges();
    const page = fixture.componentInstance;
    page.openEdit(method);
    page.closeEdit();
    page.openDelete(method);
    page.closeDelete();

    expect(page.editingMethod()).toBeNull();
    expect(page.deletingMethod()).toBeNull();
  });

  describe('form validation', () => {
    const host = () => fixture.nativeElement as HTMLElement;

    const field = (selector: string) => {
      const input = host().querySelector<HTMLInputElement>(selector);
      if (!input) {
        throw new Error(`No field ${selector}`);
      }
      return input;
    };

    const typeInto = (selector: string, value: string) => {
      const input = field(selector);
      input.value = value;
      input.dispatchEvent(new Event('input'));
    };

    const submitForm = () => {
      field('form button[type="submit"]').click();
      fixture.detectChanges();
    };

    const feedbackTexts = () =>
      Array.from(host().querySelectorAll('.invalid-feedback')).map((feedback) =>
        feedback.textContent?.trim(),
      );

    const renderList = () => {
      fixture.detectChanges();
      listResponse$.next([method]);
      fixture.detectChanges();
    };

    it('should refuse a whitespace-only display name on create and send nothing', () => {
      renderList();
      field('.btn-primary').click();
      fixture.detectChanges();
      typeInto('#payment-display-name', '   ');

      submitForm();

      expect(feedbackTexts()).toEqual(['Enter 1–100 characters.']);
      expect(field('#payment-display-name').classList).toContain('is-invalid');
      expect(createSpy).not.toHaveBeenCalled();
    });

    it('should show the display name error on edit and send nothing', () => {
      renderList();
      field('tbody .btn-outline-secondary').click();
      fixture.detectChanges();
      typeInto('#edit-payment-display-name', ' ');

      submitForm();

      expect(feedbackTexts()).toEqual(['Enter 1–100 characters.']);
      expect(field('#edit-payment-display-name').classList).toContain('is-invalid');
      expect(updateSpy).not.toHaveBeenCalled();
    });

    it('should refuse a display name over 100 characters on edit', () => {
      renderList();
      field('tbody .btn-outline-secondary').click();
      fixture.detectChanges();
      typeInto('#edit-payment-display-name', 'x'.repeat(101));

      submitForm();

      expect(feedbackTexts()).toEqual(['Enter 1–100 characters.']);
      expect(updateSpy).not.toHaveBeenCalled();
    });

    it('should send the edit once the display name is fixed', () => {
      renderList();
      field('tbody .btn-outline-secondary').click();
      fixture.detectChanges();
      typeInto('#edit-payment-display-name', ' ');
      submitForm();

      typeInto('#edit-payment-display-name', 'PayPal EU');
      submitForm();

      expect(feedbackTexts()).toEqual([]);
      expect(updateSpy).toHaveBeenCalledWith('payment-1', {
        displayName: 'PayPal EU',
        enabled: true,
      });
    });
  });

  it('should show a busy Save button while the edit is saved, and restore it on failure', () => {
    fixture.detectChanges();
    listResponse$.next([method]);
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    host.querySelector<HTMLButtonElement>('tbody .btn-outline-secondary')?.click();
    fixture.detectChanges();
    const save = () => host.querySelector<HTMLButtonElement>('form button[type="submit"]');

    expect(save()?.textContent?.trim()).toBe('Save');

    save()?.click();
    fixture.detectChanges();

    expect(save()?.textContent?.trim()).toBe('Saving...');
    expect(save()?.disabled).toBe(true);
    expect(updateSpy).toHaveBeenCalledTimes(1);

    // PaymentMethodNotFoundException's text.
    const notFound = "Payment method 'payment-1' was not found.";
    updateResponse$.error(
      new HttpErrorResponse({ status: 404, error: { status: 404, detail: notFound } }),
    );
    fixture.detectChanges();

    expect(save()?.textContent?.trim()).toBe('Save');
    expect(save()?.disabled).toBe(false);
    expect(host.querySelector('.alert-danger')?.textContent?.trim()).toBe(notFound);
  });

  it('should delete a payment method successfully', () => {
    fixture.detectChanges();
    listResponse$.next([method]);
    const page = fixture.componentInstance;
    page.openDelete(method);

    page.delete();
    deleteResponse$.next();
    deleteResponse$.complete();

    expect(page.deletingMethod()).toBeNull();
  });
});
