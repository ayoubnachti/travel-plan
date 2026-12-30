import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { CreatePaymentRequest, PayMethod, Payment, PaymentConfig } from './payment.models';

@Injectable({
  providedIn: 'root',
})
export class PaymentsService {
  private readonly http = inject(HttpClient);
  private readonly url = '/api/payments';

  /** What the pay screen needs: PayPal's public client id and the methods switched on. */
  config(): Observable<PaymentConfig> {
    return this.http.get<PaymentConfig>(`${this.url}/config`);
  }

  /** A new payment, and its PayPal order, for one attempt. The API reads the price itself. */
  create(travelId: string, method: PayMethod): Observable<Payment> {
    const request: CreatePaymentRequest = { travelId, method };
    return this.http.post<Payment>(this.url, request);
  }
}
