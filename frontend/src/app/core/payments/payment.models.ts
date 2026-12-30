export type PaymentProvider = 'STRIPE' | 'PAYPAL' | 'CARD';

export interface PaymentMethod {
  id: string;
  provider: PaymentProvider;
  displayName: string;
  available: boolean;
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface CreatePaymentMethodRequest {
  provider: PaymentProvider;
  displayName: string;
  enabled: boolean;
}

export interface UpdatePaymentMethodRequest {
  displayName: string;
  enabled: boolean;
}

/** A way to pay on the travel page (docs/contracts.md section 5). */
export type PayMethod = 'PAYPAL' | 'CARD';

/** `GET /api/payments/config`. `methods` is empty when paying is switched off. */
export interface PaymentConfig {
  clientId: string;
  currency: string;
  methods: PayMethod[];
}

/** `POST /api/payments`. The amount never comes from the browser. */
export interface CreatePaymentRequest {
  travelId: string;
  method: PayMethod;
}

/** The 201 of `POST /api/payments`. */
export interface Payment {
  id: string;
  travelId: string;
  method: PayMethod;
  amount: number;
  currency: string;
  paypalOrderId: string;
}
