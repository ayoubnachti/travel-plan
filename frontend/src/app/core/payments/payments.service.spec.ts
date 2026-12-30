import { provideHttpClient } from '@angular/common/http';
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
});
