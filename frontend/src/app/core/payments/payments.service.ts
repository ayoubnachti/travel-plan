import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, of, retry, throwError } from 'rxjs';

import { isHttpStatus } from '../http/http-status';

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

  /**
   * A new payment, and its PayPal order, for one attempt. The API reads the price itself. A 503
   * or a 504 (PayPal or travel did not answer in time) is tried once more by itself; any other
   * error, and a second 503 or 504, goes to the caller.
   */
  create(travelId: string, method: PayMethod): Observable<Payment> {
    const request: CreatePaymentRequest = { travelId, method };
    return this.http.post<Payment>(this.url, request).pipe(
      retry({
        count: 1,
        delay: (error: unknown) =>
          isHttpStatus(error, 503) || isHttpStatus(error, 504) ? of(null) : throwError(() => error),
      }),
    );
  }
}
