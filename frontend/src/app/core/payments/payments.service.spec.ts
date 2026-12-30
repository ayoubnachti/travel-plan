import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { Payment, PaymentConfig } from './payment.models';
import { PaymentsService } from './payments.service';

describe('PaymentsService', () => {
  let service: PaymentsService;
  let httpTesting: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(PaymentsService);
    httpTesting = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTesting.verify();
  });

  it('should load the payment config', () => {
    const config: PaymentConfig = { clientId: 'client-1', currency: 'EUR', methods: ['PAYPAL'] };

    service.config().subscribe((response) => expect(response).toEqual(config));

    const request = httpTesting.expectOne('/api/payments/config');
    expect(request.request.method).toBe('GET');
    request.flush(config);
  });

  it('should create a payment with only the travel and the method', () => {
    const payment: Payment = {
      id: 'payment-1',
      travelId: 'travel-1',
      method: 'CARD',
      amount: 499,
      currency: 'EUR',
      paypalOrderId: 'ORDER-1',
    };

    service.create('travel-1', 'CARD').subscribe((response) => expect(response).toEqual(payment));

    const request = httpTesting.expectOne('/api/payments');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ travelId: 'travel-1', method: 'CARD' });
    request.flush(payment, { status: 201, statusText: 'Created' });
  });

  describe('trying once more on 503 or 504', () => {
    const payment: Payment = {
      id: 'payment-1',
      travelId: 'travel-1',
      method: 'PAYPAL',
      amount: 499,
      currency: 'EUR',
      paypalOrderId: 'ORDER-1',
    };
    let values: Payment[];
    let errors: HttpErrorResponse[];

    beforeEach(() => {
      values = [];
      errors = [];
      service.create('travel-1', 'PAYPAL').subscribe({
        next: (value) => values.push(value),
        error: (error: HttpErrorResponse) => errors.push(error),
      });
    });

    function fail(status: number, detail: string): void {
      httpTesting.expectOne('/api/payments').flush({ detail }, { status, statusText: 'Error' });
    }

    it.each([503, 504])('sends the same request again after a %i, and gives its 201', (status) => {
      fail(status, 'PayPal did not answer.');

      const again = httpTesting.expectOne('/api/payments');
      expect(again.request.body).toEqual({ travelId: 'travel-1', method: 'PAYPAL' });
      again.flush(payment, { status: 201, statusText: 'Created' });

      expect(values).toEqual([payment]);
      expect(errors).toEqual([]);
    });

    it('gives the second error after a 503 twice, without a third request', () => {
      fail(503, 'First.');
      fail(503, 'PayPal is not available right now. Try again in a few seconds.');

      httpTesting.expectNone('/api/payments');
      expect(values).toEqual([]);
      expect(errors.map((error) => [error.status, error.error.detail])).toEqual([
        [503, 'PayPal is not available right now. Try again in a few seconds.'],
      ]);
    });

    it.each([400, 404, 409, 500])('does not send again after a %i', (status) => {
      fail(status, 'Refused.');

      httpTesting.expectNone('/api/payments');
      expect(errors.map((error) => error.status)).toEqual([status]);
    });
  });
});
