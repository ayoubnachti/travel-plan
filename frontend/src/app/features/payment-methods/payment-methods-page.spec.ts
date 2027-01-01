import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';
import type { Mock } from 'vitest';

import { PaymentMethodsService } from '../../core/payments/payment-methods.service';
import { PaymentMethod } from '../../core/payments/payment.models';
import { PaymentMethodsPage } from './payment-methods-page';

describe('PaymentMethodsPage', () => {
  // ProblemDetail texts from PaymentMethodService, PaymentMethodNotFoundException and
  // GatewayErrorHandler.
  const duplicateDetail = 'A PAYPAL payment method already exists.';
  const inUseDetail = 'This payment method is in use and cannot be deleted. Disable it instead.';
  const notFoundDetail = "Payment method 'payment-1' was not found.";
  const unavailableDetail = 'The service is not available right now. Try again in a few seconds.';

  let fixture: ComponentFixture<PaymentMethodsPage>;
  let listResponse$: Subject<PaymentMethod[]>;
  let createResponse$: Subject<PaymentMethod>;
  let updateResponse$: Subject<PaymentMethod>;
  let deleteResponse$: Subject<void>;
  let listSpy: Mock<PaymentMethodsService['list']>;
  let createSpy: Mock<PaymentMethodsService['create']>;
  let updateSpy: Mock<PaymentMethodsService['update']>;
  let deleteSpy: Mock<PaymentMethodsService['delete']>;

  const method: PaymentMethod = {
    id: 'payment-1',
    provider: 'PAYPAL',
    displayName: 'PayPal',
    available: true,
    enabled: true,
    createdAt: '2026-12-17T12:00:00Z',
    updatedAt: '2026-12-17T12:00:00Z',
  };

  const stripe: PaymentMethod = {
    ...method,
    id: 'payment-2',
    provider: 'STRIPE',
    displayName: 'Stripe',
    available: false,
    enabled: false,
  };

  const problem = (status: number, detail: string) =>
    new HttpErrorResponse({ status, error: { type: 'about:blank', status, detail } });

  beforeEach(async () => {
    listResponse$ = new Subject<PaymentMethod[]>();
    createResponse$ = new Subject<PaymentMethod>();
    updateResponse$ = new Subject<PaymentMethod>();
    deleteResponse$ = new Subject<void>();
    listSpy = vi.fn<PaymentMethodsService['list']>(() => listResponse$.asObservable());
    createSpy = vi.fn<PaymentMethodsService['create']>(() => createResponse$.asObservable());
    updateSpy = vi.fn<PaymentMethodsService['update']>(() => updateResponse$.asObservable());
    deleteSpy = vi.fn<PaymentMethodsService['delete']>(() => deleteResponse$.asObservable());

    await TestBed.configureTestingModule({
      imports: [PaymentMethodsPage],
      providers: [
        {
          provide: PaymentMethodsService,
          useValue: { list: listSpy, create: createSpy, update: updateSpy, delete: deleteSpy },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(PaymentMethodsPage);
  });

  // DOM helpers: every test drives the page through its template.
  const host = () => fixture.nativeElement as HTMLElement;

  const find = <T extends Element>(selector: string, root: ParentNode = host()) => {
    const element = root.querySelector<T>(selector);
    if (!element) {
      throw new Error(`Nothing matches ${selector}`);
    }
    return element;
  };

  const button = (text: string, root: ParentNode = host()) => {
    const found = Array.from(root.querySelectorAll('button')).find(
      (candidate) => candidate.textContent?.trim() === text,
    );
    if (!found) {
      throw new Error(`No button "${text}"`);
    }
    return found;
  };

  const click = (target: HTMLElement) => {
    target.click();
    fixture.detectChanges();
  };

  const typeInto = (selector: string, value: string) => {
    const input = find<HTMLInputElement>(selector);
    input.value = value;
    input.dispatchEvent(new Event('input'));
  };

  const submitButton = () => find<HTMLButtonElement>('form button[type="submit"]');

  const submitForm = () => click(submitButton());

  const feedbackTexts = () =>
    Array.from(host().querySelectorAll('.invalid-feedback')).map((feedback) =>
      feedback.textContent?.trim(),
    );

  const dangerAlerts = () =>
    Array.from(host().querySelectorAll('.alert-danger')).map((alert) => alert.textContent?.trim());

  const confirmation = () => host().querySelector('.alert-warning');

  const renderList = (methods: PaymentMethod[] = [method]) => {
    fixture.detectChanges();
    listResponse$.next(methods);
    fixture.detectChanges();
  };

  const openEdit = () => click(find<HTMLButtonElement>('tbody .btn-outline-secondary'));

  const openDeleteConfirmation = () => click(button('Delete', find('tbody')));

  describe('list', () => {
    it('should render each method with its availability and state', () => {
      renderList([method, stripe]);

      const rows = Array.from(host().querySelectorAll('tbody tr')).map((row) =>
        Array.from(row.querySelectorAll('td'))
          .slice(0, 4)
          .map((cell) => cell.textContent?.trim()),
      );
      expect(rows).toEqual([
        ['PAYPAL', 'PayPal', 'Yes', 'Enabled'],
        ['STRIPE', 'Stripe', 'No', 'Disabled'],
      ]);
    });

    it('should make the state readable without colour: a word and a check or cross (TP-129)', () => {
      renderList([method, stripe]);

      const badges = Array.from(host().querySelectorAll<HTMLElement>('tbody .state-badge'));
      expect(badges.map((badge) => badge.textContent?.trim())).toEqual([
        'Yes',
        'Enabled',
        'No',
        'Disabled',
      ]);
      const icons = badges.map((badge) => badge.querySelector('svg')!);
      icons.forEach((icon) => expect(icon.getAttribute('aria-hidden')).toBe('true'));
      // A check (one stroke) for on, a cross (two strokes) for off.
      expect(icons.map((icon) => icon.querySelector('path')?.getAttribute('d'))).toEqual([
        'M5 12.5l4.5 4.5L19 7.5',
        'M5 12.5l4.5 4.5L19 7.5',
        'M7 7l10 10M17 7L7 17',
        'M7 7l10 10M17 7L7 17',
      ]);
    });

    it('should give the table explicit roles and label each data cell (TP-129)', () => {
      renderList([method]);

      const table = find('table');
      expect(table.getAttribute('role')).toBe('table');
      expect(table.classList).toContain('data-table--stack');
      const cells = Array.from(table.querySelectorAll('tbody tr td'));
      expect(cells.map((cell) => cell.getAttribute('role'))).toEqual(Array(5).fill('cell'));
      expect(cells.map((cell) => cell.getAttribute('data-label'))).toEqual([
        null,
        'Display name',
        'Available',
        'Enabled',
        null,
      ]);
    });

    it('should keep one full-width empty row (TP-129)', () => {
      renderList([]);

      const cell = find('tbody tr td');
      expect(cell.getAttribute('colspan')).toBe('5');
      expect(cell.classList).toContain('cell-empty');
    });

    it('should render an empty state', () => {
      renderList([]);

      expect(host().textContent).toContain('No payment methods found.');
    });

    it('should show a failed load with Retry, and load again', () => {
      fixture.detectChanges();
      listResponse$.error(problem(503, unavailableDetail));
      fixture.detectChanges();

      expect(dangerAlerts()[0]).toContain(unavailableDetail);

      listResponse$ = new Subject<PaymentMethod[]>();
      click(button('Retry'));
      listResponse$.next([method]);
      fixture.detectChanges();

      expect(listSpy).toHaveBeenCalledTimes(2);
      expect(dangerAlerts()).toEqual([]);
      expect(host().querySelector('tbody')?.textContent).toContain('PayPal');
    });
  });

  describe('create', () => {
    const fillCreateForm = () => {
      click(button('Create payment method'));
      const provider = find<HTMLSelectElement>('#payment-provider');
      provider.value = 'PAYPAL';
      provider.dispatchEvent(new Event('change'));
      typeInto('#payment-display-name', 'PayPal');
      fixture.detectChanges();
    };

    it('should warn that Stripe is unavailable while it is the chosen provider', () => {
      renderList([]);
      click(button('Create payment method'));

      expect(host().textContent).toContain('Stripe is unavailable in Morocco.');

      fillCreateForm();

      expect(host().textContent).not.toContain('Stripe is unavailable in Morocco.');
    });

    it('should send the method, show the busy button, then close and reload', () => {
      renderList([]);
      fillCreateForm();

      submitForm();

      expect(createSpy).toHaveBeenCalledWith({
        provider: 'PAYPAL',
        displayName: 'PayPal',
        enabled: true,
      });
      expect(submitButton().textContent?.trim()).toBe('Creating...');
      expect(submitButton().disabled).toBe(true);

      createResponse$.next(method);
      fixture.detectChanges();

      expect(host().querySelector('#payment-display-name')).toBeNull();
      expect(listSpy).toHaveBeenCalledTimes(2);
    });

    it('should offer Card in the provider list and create a CARD method', () => {
      renderList([]);
      click(button('Create payment method'));
      const provider = find<HTMLSelectElement>('#payment-provider');

      expect(Array.from(provider.options, (option) => [option.value, option.text])).toEqual([
        ['STRIPE', 'Stripe'],
        ['PAYPAL', 'PayPal'],
        ['CARD', 'Card'],
      ]);

      provider.value = 'CARD';
      provider.dispatchEvent(new Event('change'));
      typeInto('#payment-display-name', 'Card');
      fixture.detectChanges();
      submitForm();

      expect(host().textContent).not.toContain('Stripe is unavailable in Morocco.');
      expect(createSpy).toHaveBeenCalledWith({
        provider: 'CARD',
        displayName: 'Card',
        enabled: true,
      });
    });

    it('should show the 409 for an existing provider and keep the form open', () => {
      renderList();
      fillCreateForm();
      submitForm();

      createResponse$.error(problem(409, duplicateDetail));
      fixture.detectChanges();

      expect(dangerAlerts()).toEqual([duplicateDetail]);
      expect(find<HTMLInputElement>('#payment-display-name').value).toBe('PayPal');
      expect(submitButton().disabled).toBe(false);
    });

    it('should close the form on Cancel without sending anything', () => {
      renderList();
      click(button('Create payment method'));

      click(button('Cancel'));

      expect(host().querySelector('#payment-display-name')).toBeNull();
      expect(createSpy).not.toHaveBeenCalled();
    });

    it('should refuse a whitespace-only display name and send nothing', () => {
      renderList();
      click(button('Create payment method'));
      typeInto('#payment-display-name', '   ');

      submitForm();

      expect(feedbackTexts()).toEqual(['Enter 1–100 characters.']);
      expect(find('#payment-display-name').classList).toContain('is-invalid');
      expect(createSpy).not.toHaveBeenCalled();
    });
  });

  describe('edit', () => {
    it('should send the new name and state, then close and reload', () => {
      renderList();
      openEdit();

      expect(find('#edit-payment-method-title').textContent?.trim()).toBe('Edit PAYPAL');

      typeInto('#edit-payment-display-name', 'PayPal EU');
      click(find<HTMLInputElement>('#edit-payment-enabled'));
      submitForm();

      expect(updateSpy).toHaveBeenCalledWith('payment-1', {
        displayName: 'PayPal EU',
        enabled: false,
      });

      updateResponse$.next({ ...method, displayName: 'PayPal EU', enabled: false });
      fixture.detectChanges();

      expect(host().querySelector('#edit-payment-display-name')).toBeNull();
      expect(listSpy).toHaveBeenCalledTimes(2);
    });

    it('should show a busy Save button while saving, and restore it on failure', () => {
      renderList();
      openEdit();

      expect(submitButton().textContent?.trim()).toBe('Save');

      submitForm();

      expect(submitButton().textContent?.trim()).toBe('Saving...');
      expect(submitButton().disabled).toBe(true);
      expect(updateSpy).toHaveBeenCalledTimes(1);

      updateResponse$.error(problem(404, notFoundDetail));
      fixture.detectChanges();

      expect(submitButton().textContent?.trim()).toBe('Save');
      expect(submitButton().disabled).toBe(false);
      expect(dangerAlerts()).toEqual([notFoundDetail]);
    });

    it('should close the form on Cancel without sending anything', () => {
      renderList();
      openEdit();

      click(button('Cancel'));

      expect(host().querySelector('#edit-payment-display-name')).toBeNull();
      expect(updateSpy).not.toHaveBeenCalled();
    });

    it('should show the display name error and send nothing', () => {
      renderList();
      openEdit();
      typeInto('#edit-payment-display-name', ' ');

      submitForm();

      expect(feedbackTexts()).toEqual(['Enter 1–100 characters.']);
      expect(find('#edit-payment-display-name').classList).toContain('is-invalid');
      expect(updateSpy).not.toHaveBeenCalled();
    });

    it('should refuse a display name over 100 characters', () => {
      renderList();
      openEdit();
      typeInto('#edit-payment-display-name', 'x'.repeat(101));

      submitForm();

      expect(feedbackTexts()).toEqual(['Enter 1–100 characters.']);
      expect(updateSpy).not.toHaveBeenCalled();
    });

    it('should send the edit once the display name is fixed', () => {
      renderList();
      openEdit();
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

  describe('delete', () => {
    it('should ask first, show the busy button, then delete and reload', () => {
      renderList();
      openDeleteConfirmation();

      expect(confirmation()?.textContent).toContain('Delete PayPal?');
      expect(deleteSpy).not.toHaveBeenCalled();

      click(button('Delete', find('.alert-warning')));

      expect(deleteSpy).toHaveBeenCalledWith('payment-1');
      expect(button('Deleting...').disabled).toBe(true);
      expect(button('Cancel', find('.alert-warning')).disabled).toBe(true);

      deleteResponse$.next();
      fixture.detectChanges();

      expect(confirmation()).toBeNull();
      expect(listSpy).toHaveBeenCalledTimes(2);
    });

    it('should show the 409 for a method in use and keep the confirmation open', () => {
      renderList();
      openDeleteConfirmation();
      click(button('Delete', find('.alert-warning')));

      deleteResponse$.error(problem(409, inUseDetail));
      fixture.detectChanges();

      expect(find('.alert-warning .alert-danger').textContent?.trim()).toBe(inUseDetail);
      expect(button('Delete', find('.alert-warning')).disabled).toBe(false);
      expect(listSpy).toHaveBeenCalledTimes(1);
    });

    it('should close the confirmation on Cancel without deleting', () => {
      renderList();
      openDeleteConfirmation();

      click(button('Cancel', find('.alert-warning')));

      expect(confirmation()).toBeNull();
      expect(deleteSpy).not.toHaveBeenCalled();
    });
  });
});
