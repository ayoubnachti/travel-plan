import { TestBed } from '@angular/core/testing';
import type { PayPalV6Namespace } from '@paypal/paypal-js/sdk-v6';

import { PayMethod } from './payment.models';
import {
  PAYPAL_SANDBOX,
  PAYPAL_SCRIPT_LOADER,
  PaypalSdkService,
  componentsFor,
} from './paypal-sdk.service';

describe('PaypalSdkService', () => {
  let loader: ReturnType<typeof vi.fn<() => Promise<PayPalV6Namespace | null>>>;
  let createInstance: ReturnType<typeof vi.fn>;
  let instance: Record<string, ReturnType<typeof vi.fn>>;
  let service: PaypalSdkService;

  function namespace(): PayPalV6Namespace {
    return { createInstance, version: '6.0.0' } as unknown as PayPalV6Namespace;
  }

  beforeEach(() => {
    instance = {
      findEligibleMethods: vi.fn(),
      createPayPalOneTimePaymentSession: vi.fn(),
      createCardFieldsOneTimePaymentSession: vi.fn(),
    };
    createInstance = vi.fn(() => Promise.resolve(instance));
    loader = vi.fn(() => Promise.resolve(namespace()));

    TestBed.configureTestingModule({
      providers: [{ provide: PAYPAL_SCRIPT_LOADER, useValue: loader }],
    });
    service = TestBed.inject(PaypalSdkService);
  });

  it('sets the sandbox and the French test buyer together', () => {
    expect(PAYPAL_SANDBOX).toEqual({ environment: 'sandbox', testBuyerCountry: 'FR' });
  });

  it('loads the script once for many instances', async () => {
    await service.createInstance('client-1', ['PAYPAL']);
    await service.createInstance('client-1', ['CARD']);

    expect(loader).toHaveBeenCalledTimes(1);
    expect(createInstance).toHaveBeenCalledTimes(2);
  });

  it('loads again after a failed load', async () => {
    loader.mockReturnValueOnce(Promise.reject(new Error('blocked')));

    await expect(service.load()).rejects.toThrow('blocked');
    await expect(service.load()).resolves.toBeDefined();
    expect(loader).toHaveBeenCalledTimes(2);
  });

  it('treats a script without the paypal global as a failed load', async () => {
    loader.mockReturnValueOnce(Promise.resolve(null));

    await expect(service.load()).rejects.toThrow('PayPal SDK is not available.');
    await expect(service.load()).resolves.toBeDefined();
  });

  it.each<[PayMethod[], string[]]>([
    [
      ['PAYPAL', 'CARD'],
      ['paypal-payments', 'card-fields'],
    ],
    [['PAYPAL'], ['paypal-payments']],
    [['CARD'], ['card-fields']],
    [[], []],
  ])('asks for the right components for %j', (methods, components) => {
    expect(componentsFor(methods)).toEqual(components);
  });

  it('creates the instance with the client id, the checkout page and the test buyer, and no client token', async () => {
    await service.createInstance('client-1', ['CARD', 'PAYPAL']);

    expect(createInstance).toHaveBeenCalledWith({
      clientId: 'client-1',
      components: ['paypal-payments', 'card-fields'],
      pageType: 'checkout',
      testBuyerCountry: 'FR',
    });
  });

  it('checks PayPal eligibility in EUR', async () => {
    instance['findEligibleMethods'].mockResolvedValue({
      isEligible: (method: string) => method === 'paypal',
    });
    const sdk = await service.createInstance('client-1', ['PAYPAL']);

    await expect(sdk.paypalEligible()).resolves.toBe(true);
    expect(instance['findEligibleMethods']).toHaveBeenCalledWith({ currencyCode: 'EUR' });
  });

  it('starts PayPal in auto mode with the order promise, and passes the order id on approval', async () => {
    const session = { start: vi.fn(() => Promise.resolve()), destroy: vi.fn() };
    instance['createPayPalOneTimePaymentSession'].mockReturnValue(session);
    const sdk = await service.createInstance('client-1', ['PAYPAL']);
    const callbacks = { onApprove: vi.fn(), onCancel: vi.fn(), onError: vi.fn() };

    const paypal = sdk.createPayPalSession(callbacks);
    const order = Promise.resolve({ orderId: 'ORDER-1' });
    await paypal.start(order);
    paypal.destroy();

    expect(session.start).toHaveBeenCalledWith({ presentationMode: 'auto' }, order);
    expect(session.destroy).toHaveBeenCalled();
    const options = instance['createPayPalOneTimePaymentSession'].mock.calls[0][0];
    await options.onApprove({ orderId: 'ORDER-1', fundingSource: 'paypal' });
    options.onCancel({});
    options.onError(new Error('x'));
    expect(callbacks.onApprove).toHaveBeenCalledWith('ORDER-1');
    expect(callbacks.onCancel).toHaveBeenCalled();
    expect(callbacks.onError).toHaveBeenCalled();
  });

  describe('card fields', () => {
    let session: {
      createCardFieldsComponent: ReturnType<typeof vi.fn>;
      on: ReturnType<typeof vi.fn>;
      submit: ReturnType<typeof vi.fn>;
      destroy: ReturnType<typeof vi.fn>;
    };
    let fields: { type: string; element: HTMLElement & { destroy: () => void } }[];

    beforeEach(() => {
      fields = [];
      session = {
        createCardFieldsComponent: vi.fn(({ type }: { type: string }) => {
          const element = Object.assign(document.createElement('div'), { destroy: vi.fn() });
          fields.push({ type, element });
          return element;
        }),
        on: vi.fn(() => Promise.resolve()),
        submit: vi.fn(() =>
          Promise.resolve({
            state: 'succeeded',
            data: { orderId: 'ORDER-1', liabilityShift: 'POSSIBLE' },
          }),
        ),
        destroy: vi.fn(),
      };
      instance['createCardFieldsOneTimePaymentSession'].mockReturnValue(session);
    });

    it('mounts number, expiry and CVV with labels, and destroys them with the session', async () => {
      const sdk = await service.createInstance('client-1', ['CARD']);
      const card = sdk.createCardSession();
      const containers = {
        number: document.createElement('div'),
        expiry: document.createElement('div'),
        cvv: document.createElement('div'),
      };

      card.mount(containers);

      expect(fields.map((field) => field.type)).toEqual(['number', 'expiry', 'cvv']);
      expect(containers.number.firstChild).toBe(fields[0].element);
      for (const call of session.createCardFieldsComponent.mock.calls) {
        expect(call[0].ariaLabel).toBeTruthy();
      }

      card.destroy();
      for (const field of fields) {
        expect(field.element.destroy).toHaveBeenCalled();
      }
      expect(session.destroy).toHaveBeenCalled();
    });

    it('is valid only when the three fields are valid', async () => {
      const sdk = await service.createInstance('client-1', ['CARD']);
      const listener = vi.fn();
      sdk.createCardSession().onValidityChange(listener);
      const handler = session.on.mock.calls[0][1];
      const state = (number: boolean, expiry: boolean, cvv: boolean) => ({
        data: {
          number: { isValid: number },
          expiry: { isValid: expiry },
          cvv: { isValid: cvv },
        },
      });

      handler(state(true, true, false));
      handler(state(true, true, true));

      expect(session.on.mock.calls[0][0]).toBe('validitychange');
      expect(listener.mock.calls).toEqual([[false], [true]]);
    });

    it('submits the order with the name and returns the state and liability shift', async () => {
      const sdk = await service.createInstance('client-1', ['CARD']);

      const result = await sdk.createCardSession().submit('ORDER-1', 'Ada Lovelace');

      expect(session.submit).toHaveBeenCalledWith('ORDER-1', { name: 'Ada Lovelace' });
      expect(result).toEqual({ state: 'succeeded', liabilityShift: 'POSSIBLE' });
    });
  });
});
