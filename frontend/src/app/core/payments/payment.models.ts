export type PaymentProvider = 'STRIPE' | 'PAYPAL';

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
