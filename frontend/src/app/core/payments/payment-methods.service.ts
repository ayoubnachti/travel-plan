import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import {
  CreatePaymentMethodRequest,
  PaymentMethod,
  UpdatePaymentMethodRequest,
} from './payment.models';

@Injectable({
  providedIn: 'root',
})
export class PaymentMethodsService {
  private readonly http = inject(HttpClient);
  private readonly url = '/api/payment-methods';

  list(): Observable<PaymentMethod[]> {
    return this.http.get<PaymentMethod[]>(this.url);
  }

  get(id: string): Observable<PaymentMethod> {
    return this.http.get<PaymentMethod>(`${this.url}/${id}`);
  }

  create(request: CreatePaymentMethodRequest): Observable<PaymentMethod> {
    return this.http.post<PaymentMethod>(this.url, request);
  }

  update(id: string, request: UpdatePaymentMethodRequest): Observable<PaymentMethod> {
    return this.http.put<PaymentMethod>(`${this.url}/${id}`, request);
  }

  delete(id: string): Observable<void> {
    return this.http.delete<void>(`${this.url}/${id}`);
  }
}
