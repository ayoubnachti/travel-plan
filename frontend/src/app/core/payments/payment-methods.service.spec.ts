import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { PaymentMethodsService } from './payment-methods.service';
import { PaymentMethod } from './payment.models';

describe('PaymentMethodsService', () => {
  let service: PaymentMethodsService;
  let httpTesting: HttpTestingController;

  const method: PaymentMethod = {
    id: 'payment-1',
    provider: 'PAYPAL',
    displayName: 'PayPal',
    available: true,
    enabled: true,
    createdAt: '2026-12-17T12:00:00Z',
    updatedAt: '2026-12-17T12:00:00Z',
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), PaymentMethodsService],
    });
    service = TestBed.inject(PaymentMethodsService);
    httpTesting = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTesting.verify();
  });

  it('should list payment methods', () => {
    service.list().subscribe((response) => expect(response).toEqual([method]));

    const request = httpTesting.expectOne('/api/payment-methods');
    expect(request.request.method).toBe('GET');
    request.flush([method]);
  });

  it('should get a payment method', () => {
    service.get(method.id).subscribe((response) => expect(response).toEqual(method));

    const request = httpTesting.expectOne('/api/payment-methods/payment-1');
    expect(request.request.method).toBe('GET');
    request.flush(method);
  });

  it('should create a payment method', () => {
    const body = { provider: 'PAYPAL' as const, displayName: 'PayPal', enabled: true };

    service.create(body).subscribe();

    const request = httpTesting.expectOne('/api/payment-methods');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    request.flush(method, { status: 201, statusText: 'Created' });
  });

  it('should update a payment method', () => {
    const body = { displayName: 'PayPal EU', enabled: false };

    service.update(method.id, body).subscribe();

    const request = httpTesting.expectOne('/api/payment-methods/payment-1');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual(body);
    request.flush({ ...method, ...body });
  });

  it('should delete a payment method', () => {
    service.delete(method.id).subscribe();

    const request = httpTesting.expectOne('/api/payment-methods/payment-1');
    expect(request.request.method).toBe('DELETE');
    request.flush(null, { status: 204, statusText: 'No Content' });
  });
});
