// Test double for PaypalSdkService: no test loads PayPal's script. Plain TypeScript, no test
// framework, so the app's type check accepts it; only specs import it.
import { PayMethod } from './payment.models';
import {
  CardFieldContainers,
  CardResult,
  CardSession,
  PayPalButtonSession,
  PayPalCallbacks,
  PaySdk,
} from './paypal-sdk.service';

export class FakePayPalSession implements PayPalButtonSession {
  readonly orders: Promise<{ orderId: string }>[] = [];
  destroyed = false;
  /** What `start` gives back. It never settles unless a test sets it. */
  startResult: Promise<void> = new Promise<void>(() => undefined);

  constructor(readonly callbacks: PayPalCallbacks) {}

  start(order: Promise<{ orderId: string }>): Promise<void> {
    this.orders.push(order);
    return this.startResult;
  }

  destroy(): void {
    this.destroyed = true;
  }
}

export class FakeCardSession implements CardSession {
  mounted: CardFieldContainers | null = null;
  mountError: Error | null = null;
  destroyed = false;
  readonly submits: {
    orderId: string;
    name: string;
    resolve: (result: CardResult) => void;
    reject: (error: unknown) => void;
  }[] = [];
  private validity: ((valid: boolean) => void) | null = null;

  mount(containers: CardFieldContainers): void {
    if (this.mountError) {
      throw this.mountError;
    }
    this.mounted = containers;
  }

  onValidityChange(listener: (valid: boolean) => void): void {
    this.validity = listener;
  }

  /** What PayPal's `validitychange` would say for the three fields together. */
  setValid(valid: boolean): void {
    this.validity?.(valid);
  }

  submit(orderId: string, name: string): Promise<CardResult> {
    return new Promise<CardResult>((resolve, reject) =>
      this.submits.push({ orderId, name, resolve, reject }),
    );
  }

  destroy(): void {
    this.destroyed = true;
  }
}

export class FakePaypalSdk {
  readonly instances: { clientId: string; methods: PayMethod[] }[] = [];
  readonly paypalSessions: FakePayPalSession[] = [];
  readonly cardSessions: FakeCardSession[] = [];
  /** Number of next `createInstance` calls that fail, as when an ad blocker stops the script. */
  failLoads = 0;
  paypalEligible = true;
  cardSessionFails = false;
  cardMountError: Error | null = null;

  createInstance(clientId: string, methods: readonly PayMethod[]): Promise<PaySdk> {
    this.instances.push({ clientId, methods: [...methods] });
    if (this.failLoads > 0) {
      this.failLoads--;
      return Promise.reject(new Error('The script failed to load.'));
    }
    const sdk: PaySdk = {
      paypalEligible: () => Promise.resolve(this.paypalEligible),
      createPayPalSession: (callbacks) => {
        const session = new FakePayPalSession(callbacks);
        this.paypalSessions.push(session);
        return session;
      },
      createCardSession: () => {
        if (this.cardSessionFails) {
          throw new Error('Card fields are not available.');
        }
        const session = new FakeCardSession();
        session.mountError = this.cardMountError;
        this.cardSessions.push(session);
        return session;
      },
    };
    return Promise.resolve(sdk);
  }
}

/** Lets every pending promise and timer callback run. */
export function settle(): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve));
}
