import { Injectable, InjectionToken, inject } from '@angular/core';
// Types only: erased at build time. The SDK's code comes in through the dynamic import below,
// so it is not in the first bundle.
import type {
  CardFieldComponent,
  CardFieldsOneTimePaymentSession,
  Components,
  OneTimePaymentSession,
  PayPalV6Namespace,
  SdkInstance,
} from '@paypal/paypal-js/sdk-v6';

import { PayMethod } from './payment.models';

/**
 * Sandbox only, both values together. `testBuyerCountry` is a sandbox-only setting: we test from
 * Morocco with a French sandbox account, and PayPal offers the buyer what their country allows.
 * Going live means `environment: 'production'` and removing `testBuyerCountry`.
 */
export const PAYPAL_SANDBOX = { environment: 'sandbox', testBuyerCountry: 'FR' } as const;

/** Loads PayPal's v6 core script. Tests replace it: no test loads PayPal's script. */
export type PayPalScriptLoader = () => Promise<PayPalV6Namespace | null>;

export const PAYPAL_SCRIPT_LOADER = new InjectionToken<PayPalScriptLoader>('PAYPAL_SCRIPT_LOADER', {
  providedIn: 'root',
  factory: () => () =>
    import('@paypal/paypal-js/sdk-v6').then(({ loadCoreSdkScript }) =>
      loadCoreSdkScript({ environment: PAYPAL_SANDBOX.environment }),
    ),
});

/** Only the SDK components for the methods the admin switched on. */
export function componentsFor(methods: readonly PayMethod[]): Components[] {
  const components: Components[] = [];
  if (methods.includes('PAYPAL')) {
    components.push('paypal-payments');
  }
  if (methods.includes('CARD')) {
    components.push('card-fields');
  }
  return components;
}

/** What the PayPal button needs to hear back. They run outside Angular: update signals only. */
export interface PayPalCallbacks {
  onApprove: (orderId: string) => void;
  onCancel: () => void;
  onError: () => void;
}

export interface PayPalButtonSession {
  /**
   * Opens PayPal's window. Call it in the click handler with no `await` before it, or the browser
   * blocks the window. `order` gives the PayPal order id once our API has created the payment.
   */
  start(order: Promise<{ orderId: string }>): Promise<void>;
  destroy(): void;
}

export interface CardFieldContainers {
  number: HTMLElement;
  expiry: HTMLElement;
  cvv: HTMLElement;
}

/** What `submit` says. `state` is `succeeded`, `canceled` or `failed`. */
export interface CardResult {
  state: string;
  liabilityShift?: string;
}

export interface CardSession {
  /** PayPal's own fields: card data never touches our code, our API or our logs. */
  mount(containers: CardFieldContainers): void;
  /** `true` when number, expiry and CVV are all valid. */
  onValidityChange(listener: (valid: boolean) => void): void;
  /**
   * Pays the order. `name` is the name on card from our own input. It is the one place the name
   * reaches PayPal: switching to the SDK's `name` field changes only this file and the pay panel's
   * name input.
   */
  submit(orderId: string, name: string): Promise<CardResult>;
  destroy(): void;
}

/** The SDK, narrowed to what the pay panel uses. */
export interface PaySdk {
  /** Whether PayPal can be offered to this buyer, in EUR. */
  paypalEligible(): Promise<boolean>;
  createPayPalSession(callbacks: PayPalCallbacks): PayPalButtonSession;
  createCardSession(): CardSession;
}

/** The only class that knows PayPal's browser SDK (v6). */
@Injectable({
  providedIn: 'root',
})
export class PaypalSdkService {
  private readonly loadScript = inject(PAYPAL_SCRIPT_LOADER);
  private namespace: Promise<PayPalV6Namespace> | null = null;

  /** Loads the script once. A failed load is forgotten, so the next call tries again. */
  load(): Promise<PayPalV6Namespace> {
    this.namespace ??= this.loadScript()
      .then((paypal) => {
        if (!paypal) {
          throw new Error('PayPal SDK is not available.');
        }
        return paypal;
      })
      .catch((error: unknown) => {
        this.namespace = null;
        throw error;
      });
    return this.namespace;
  }

  /** One SDK instance for these methods. No client token: PayPal needs one only for Fastlane. */
  async createInstance(clientId: string, methods: readonly PayMethod[]): Promise<PaySdk> {
    const paypal = await this.load();
    const instance = await paypal.createInstance({
      clientId,
      components: componentsFor(methods),
      pageType: 'checkout',
      testBuyerCountry: PAYPAL_SANDBOX.testBuyerCountry,
    });
    return wrap(instance);
  }
}

function wrap(instance: SdkInstance<Components[]>): PaySdk {
  return {
    paypalEligible: async () => {
      const methods = await instance.findEligibleMethods({ currencyCode: 'EUR' });
      return methods.isEligible('paypal');
    },
    createPayPalSession: (callbacks) =>
      paypalSession(
        instance.createPayPalOneTimePaymentSession({
          onApprove: async (data) => callbacks.onApprove(data.orderId),
          onCancel: () => callbacks.onCancel(),
          onError: () => callbacks.onError(),
        }),
      ),
    createCardSession: () => cardSession(instance.createCardFieldsOneTimePaymentSession()),
  };
}

function paypalSession(session: OneTimePaymentSession): PayPalButtonSession {
  return {
    start: (order) => session.start({ presentationMode: 'auto' }, order).then(() => undefined),
    destroy: () => session.destroy(),
  };
}

function cardSession(session: CardFieldsOneTimePaymentSession): CardSession {
  const fields: CardFieldComponent[] = [];

  return {
    mount: (containers) => {
      const labels = { number: 'Card number', expiry: 'Expiry date', cvv: 'Security code (CVV)' };
      for (const type of ['number', 'expiry', 'cvv'] as const) {
        const field = session.createCardFieldsComponent({ type, ariaLabel: labels[type] });
        containers[type].appendChild(field);
        fields.push(field);
      }
    },
    onValidityChange: (listener) => {
      // If the listener can't be set, the fields never count as valid and Pay stays off.
      session
        .on('validitychange', ({ data }) =>
          listener(data.number.isValid && data.expiry.isValid && data.cvv.isValid),
        )
        .catch(() => listener(false));
    },
    submit: async (orderId, name) => {
      const result = await session.submit(orderId, { name });
      return { state: result.state, liabilityShift: result.data.liabilityShift };
    },
    destroy: () => {
      for (const field of fields.splice(0)) {
        field.destroy();
      }
      session.destroy();
    },
  };
}
