import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';

import { PaymentMethodsService } from '../../core/payments/payment-methods.service';
import { PaymentMethod } from '../../core/payments/payment.models';
import { PaymentMethodsPage } from './payment-methods-page';

describe('PaymentMethodsPage', () => {
  let fixture: ComponentFixture<PaymentMethodsPage>;
  let listResponse$: Subject<PaymentMethod[]>;
  let createResponse$: Subject<PaymentMethod>;
  let updateResponse$: Subject<PaymentMethod>;
  let deleteResponse$: Subject<void>;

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

    await TestBed.configureTestingModule({
      imports: [PaymentMethodsPage],
      providers: [
        {
          provide: PaymentMethodsService,
          useValue: {
            list: () => listResponse$.asObservable(),
            create: () => createResponse$.asObservable(),
            update: () => updateResponse$.asObservable(),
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
