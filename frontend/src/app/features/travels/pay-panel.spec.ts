import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';

import { Booking, BookingStatus, MyTrip } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { FakePaypalSdk, settle } from '../../core/payments/fake-paypal-sdk';
import { PayMethod, Payment, PaymentConfig } from '../../core/payments/payment.models';
import { PaymentsService } from '../../core/payments/payments.service';
import { PaypalSdkService } from '../../core/payments/paypal-sdk.service';
import { Travel } from '../../core/travels/travel.models';
import {
  CARD_BANK_MESSAGE,
  CARD_REFUSED_MESSAGE,
  CARD_UNAVAILABLE_MESSAGE,
  NOTHING_TO_PAY_WITH_MESSAGE,
  PAY_CANCELLED_MESSAGE,
  PAY_ERROR_MESSAGE,
  PAY_FORM_FAILED_MESSAGE,
  PAY_OFF_MESSAGE,
  PAYPAL_STUCK_AFTER_MS,
  PayPanel,
} from './pay-panel';

function travel(changes: Partial<Travel> = {}): Travel {
  return {
    id: 'travel-1',
    title: 'Desert week',
    description: null,
    startDate: '2027-02-01',
    endDate: '2027-02-07',
    durationDays: 7,
    capacity: 12,
    price: 1290,
    managerId: 'manager-1',
    version: 1,
    destinations: [],
    activities: [],
    accommodations: [],
    transports: [],
    ...changes,
  };
}

function payment(n: number, method: PayMethod = 'PAYPAL'): Payment {
  return {
    id: `payment-${n}`,
    travelId: 'travel-1',
    method,
    amount: 1290,
    currency: 'EUR',
    paypalOrderId: `ORDER-${n}`,
  };
}

function booking(status: BookingStatus, paymentId = 'payment-1'): Booking {
  return {
    id: 'booking-1',
    travelId: 'travel-1',
    userId: 'traveler-1',
    createdAt: '2027-01-07T12:00:00Z',
    status,
    amountPaid: status === 'CONFIRMED' ? 1290 : 0,
    paidWith: status === 'CONFIRMED' ? 'PAYPAL' : null,
    paymentId,
    cancelledAt: null,
  };
}

function myTrip(status: BookingStatus, paymentId: string): MyTrip {
  return { ...booking(status, paymentId), canCancel: true, travel: null };
}

function problem(status: number, detail?: string): HttpErrorResponse {
  return new HttpErrorResponse({ status, error: detail ? { detail } : null });
}

const CONFIG: PaymentConfig = {
  clientId: 'client-1',
  currency: 'EUR',
  methods: ['PAYPAL', 'CARD'],
};

describe('PayPanel', () => {
  let fixture: ComponentFixture<PayPanel>;
  let sdk: FakePaypalSdk;
  let configRequests: Subject<PaymentConfig>[];
  let createRequests: { travelId: string; method: PayMethod; response$: Subject<Payment> }[];
  let subscribeRequests: {
    travelId: string;
    paymentId: string | undefined;
    response$: Subject<Booking>;
  }[];
  let tripsRequests: Subject<MyTrip[]>[];
  let attempts: boolean[];
  let booked: Booking[];
  let failed: string[];

  beforeEach(async () => {
    sdk = new FakePaypalSdk();
    configRequests = [];
    createRequests = [];
    subscribeRequests = [];
    tripsRequests = [];
    attempts = [];
    booked = [];
    failed = [];

    await TestBed.configureTestingModule({
      imports: [PayPanel],
      providers: [
        { provide: PaypalSdkService, useValue: sdk },
        {
          provide: PaymentsService,
          useValue: {
            config: () => {
              const response$ = new Subject<PaymentConfig>();
              configRequests.push(response$);
              return response$.asObservable();
            },
            create: (travelId: string, method: PayMethod) => {
              const response$ = new Subject<Payment>();
              createRequests.push({ travelId, method, response$ });
              return response$.asObservable();
            },
          },
        },
        {
          provide: BookingsService,
          useValue: {
            subscribe: (travelId: string, paymentId?: string) => {
              const response$ = new Subject<Booking>();
              subscribeRequests.push({ travelId, paymentId, response$ });
              return response$.asObservable();
            },
            myTrips: () => {
              const response$ = new Subject<MyTrip[]>();
              tripsRequests.push(response$);
              return response$.asObservable();
            },
          },
        },
      ],
    }).compileComponents();
  });

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function text(): string {
    return element().textContent!.replace(/\s+/g, ' ').trim();
  }

  function create(selected: Travel = travel()): void {
    fixture = TestBed.createComponent(PayPanel);
    fixture.componentRef.setInput('travel', selected);
    fixture.componentInstance.attemptChange.subscribe((open) => attempts.push(open));
    fixture.componentInstance.booked.subscribe((value) => booked.push(value));
    fixture.componentInstance.failed.subscribe((value) => failed.push(value));
    fixture.detectChanges();
  }

  async function answer<T>(subject: Subject<T> | undefined, value: T): Promise<void> {
    subject!.next(value);
    subject!.complete();
    await settle();
    fixture.detectChanges();
  }

  async function fail<T>(subject: Subject<T> | undefined, error: unknown): Promise<void> {
    subject!.error(error);
    await settle();
    fixture.detectChanges();
  }

  /** Opens the panel with this config, ready to pay. */
  async function open(config: PaymentConfig = CONFIG, selected: Travel = travel()): Promise<void> {
    create(selected);
    await answer(configRequests.at(-1), config);
    await settle();
    fixture.detectChanges();
  }

  async function update(): Promise<void> {
    await settle();
    fixture.detectChanges();
  }

  function paypalButton(): (HTMLElement & { disabled?: boolean }) | null {
    return element().querySelector('paypal-button');
  }

  function cardButton(): HTMLButtonElement | null {
    return element().querySelector('.pay-card-submit');
  }

  function nameInput(): HTMLInputElement {
    return element().querySelector('#card-name')!;
  }

  function button(label: string): HTMLButtonElement | undefined {
    return Array.from(element().querySelectorAll('button')).find(
      (candidate) => candidate.textContent!.trim() === label,
    );
  }

  function alerts(): string[] {
    return Array.from(element().querySelectorAll('[role="alert"]'), (alert) =>
      alert.textContent!.replace(/\s+/g, ' ').trim(),
    );
  }

  async function typeName(name: string): Promise<void> {
    nameInput().value = name;
    nameInput().dispatchEvent(new Event('input'));
    await update();
  }

  /** Clicks PayPal, answers the payment and approves it in PayPal's window. */
  async function approveWithPayPal(n = 1): Promise<void> {
    paypalButton()!.click();
    await answer(createRequests.at(-1)?.response$, payment(n));
    sdk.paypalSessions[0].callbacks.onApprove(`ORDER-${n}`);
    await update();
  }

  async function readyCard(name = 'Ada Lovelace'): Promise<void> {
    sdk.cardSessions[0].setValid(true);
    await typeName(name);
  }

  /** Clicks Pay, answers the payment, and returns PayPal's pending card submit. */
  async function payByCard(
    n = 1,
  ): Promise<FakePaypalSdk['cardSessions'][number]['submits'][number]> {
    cardButton()!.click();
    await answer(createRequests.at(-1)?.response$, payment(n, 'CARD'));
    return sdk.cardSessions[0].submits.at(-1)!;
  }

  describe('states', () => {
    it('shows the loading text until the config and the SDK are in', async () => {
      create();
      expect(text()).toContain('Loading the payment form...');
      expect(paypalButton()).toBeNull();

      await answer(configRequests[0], CONFIG);
      await update();

      expect(text()).not.toContain('Loading the payment form...');
      expect(paypalButton()).not.toBeNull();
    });

    it('says that online payment is off when no method is switched on, without loading the SDK', async () => {
      await open({ ...CONFIG, methods: [] });

      expect(text()).toContain(PAY_OFF_MESSAGE);
      expect(sdk.instances).toEqual([]);
      expect(paypalButton()).toBeNull();
      expect(cardButton()).toBeNull();
    });

    it('shows the ad blocker text with Retry when the SDK does not load, and Retry loads it again', async () => {
      sdk.failLoads = 1;
      await open();

      expect(alerts()).toEqual([`${PAY_FORM_FAILED_MESSAGE} Retry`]);
      expect(paypalButton()).toBeNull();

      button('Retry')!.click();
      await answer(configRequests[1], CONFIG);
      await update();

      expect(sdk.instances).toHaveLength(2);
      expect(alerts()).toEqual([]);
      expect(paypalButton()).not.toBeNull();
    });

    it("shows the config's error with Retry when the config fails", async () => {
      create();
      await fail(configRequests[0], problem(503, 'Payments are not available.'));

      expect(alerts()).toEqual(['Payments are not available. Retry']);
    });

    it('is ready with the price, PayPal and the card form, and creates no payment on open', async () => {
      await open();

      expect(element().querySelector('h3')!.textContent!.trim()).toBe(
        'Subscribe and pay €1,290.00',
      );
      expect(sdk.instances).toEqual([{ clientId: 'client-1', methods: ['PAYPAL', 'CARD'] }]);
      expect(paypalButton()!.getAttribute('type')).toBe('pay');
      expect(cardButton()!.textContent!.trim()).toBe('Pay €1,290.00');
      const mounted = sdk.cardSessions[0].mounted!;
      expect(mounted.number.classList).toContain('pay-card-field');
      expect(mounted.expiry).not.toBe(mounted.number);
      expect(mounted.cvv).not.toBe(mounted.expiry);
      expect(createRequests).toEqual([]);
    });

    it('loads only the methods that are on', async () => {
      await open({ ...CONFIG, methods: ['CARD'] });

      expect(sdk.instances[0].methods).toEqual(['CARD']);
      expect(paypalButton()).toBeNull();
      expect(cardButton()).not.toBeNull();
    });

    it('hides PayPal when PayPal says it is not eligible, and keeps the card form', async () => {
      sdk.paypalEligible = false;
      await open();

      expect(paypalButton()).toBeNull();
      expect(cardButton()).not.toBeNull();
    });

    it('says card payment is not available when the card session fails', async () => {
      sdk.cardSessionFails = true;
      await open();

      expect(text()).toContain(CARD_UNAVAILABLE_MESSAGE);
      expect(cardButton()).toBeNull();
      expect(paypalButton()).not.toBeNull();
    });

    it('says card payment is not available when the card fields do not mount', async () => {
      sdk.cardMountError = new Error('no iframe');
      await open();

      expect(text()).toContain(CARD_UNAVAILABLE_MESSAGE);
      expect(sdk.cardSessions[0].destroyed).toBe(true);
    });

    it('says so when no way to pay is left', async () => {
      sdk.paypalEligible = false;
      await open({ ...CONFIG, methods: ['PAYPAL'] });

      expect(text()).toContain(NOTHING_TO_PAY_WITH_MESSAGE);
    });
  });

  describe('PayPal', () => {
    beforeEach(async () => {
      await open();
    });

    it('creates the payment at the click and starts PayPal in the same click, before any answer', () => {
      paypalButton()!.click();

      expect(createRequests).toHaveLength(1);
      expect(createRequests[0]).toMatchObject({ travelId: 'travel-1', method: 'PAYPAL' });
      expect(createRequests[0].response$.observed).toBe(true);
      // No answer yet, and start already has the order promise.
      expect(sdk.paypalSessions[0].orders).toHaveLength(1);
    });

    it('gives PayPal the order id of the payment', async () => {
      paypalButton()!.click();
      await answer(createRequests[0].response$, payment(1));

      await expect(sdk.paypalSessions[0].orders[0]).resolves.toEqual({ orderId: 'ORDER-1' });
    });

    it('does nothing on a second click, and disables both ways to pay while the attempt runs', async () => {
      await readyCard();
      paypalButton()!.click();
      fixture.detectChanges();
      paypalButton()!.click();
      cardButton()!.click();
      fixture.detectChanges();

      expect(createRequests).toHaveLength(1);
      expect(sdk.paypalSessions[0].orders).toHaveLength(1);
      expect(paypalButton()!.disabled).toBe(true);
      expect(cardButton()!.disabled).toBe(true);
      expect(attempts).toEqual([true]);
    });

    it('subscribes with the payment id once PayPal approves', async () => {
      await approveWithPayPal();

      expect(subscribeRequests).toHaveLength(1);
      expect(subscribeRequests[0]).toMatchObject({ travelId: 'travel-1', paymentId: 'payment-1' });
    });

    it('ignores an approval for another order', async () => {
      paypalButton()!.click();
      await answer(createRequests[0].response$, payment(1));
      sdk.paypalSessions[0].callbacks.onApprove('ORDER-OTHER');

      expect(subscribeRequests).toEqual([]);
    });

    it('says the payment was cancelled when the window is closed, and a new click creates a new payment', async () => {
      paypalButton()!.click();
      await answer(createRequests[0].response$, payment(1));
      sdk.paypalSessions[0].callbacks.onCancel();
      await update();

      expect(alerts()).toEqual([PAY_CANCELLED_MESSAGE]);
      expect(subscribeRequests).toEqual([]);
      expect(attempts).toEqual([true, false]);
      expect(paypalButton()!.disabled).toBe(false);

      paypalButton()!.click();
      expect(createRequests).toHaveLength(2);
      expect(sdk.paypalSessions[0].orders).toHaveLength(2);
    });

    it("shows our API's detail when creating the payment failed", async () => {
      paypalButton()!.click();
      await fail(
        createRequests[0].response$,
        problem(409, 'Subscriptions close 3 days before the travel starts.'),
      );
      sdk.paypalSessions[0].callbacks.onError();
      await update();

      expect(alerts()).toEqual(['Subscriptions close 3 days before the travel starts.']);
      expect(attempts).toEqual([true, false]);
    });

    it("shows a general message on PayPal's own error", async () => {
      paypalButton()!.click();
      await answer(createRequests[0].response$, payment(1));
      sdk.paypalSessions[0].callbacks.onError();
      await update();

      expect(alerts()).toEqual([PAY_ERROR_MESSAGE]);
    });

    it('shows the general message when start itself fails', async () => {
      sdk.paypalSessions[0].startResult = Promise.reject(new Error('popup blocked'));
      paypalButton()!.click();
      await update();

      expect(alerts()).toEqual([PAY_ERROR_MESSAGE]);
    });
  });

  describe('card', () => {
    beforeEach(async () => {
      await open();
    });

    it('enables Pay only when the three fields are valid and the name is filled', async () => {
      expect(cardButton()!.disabled).toBe(true);

      sdk.cardSessions[0].setValid(true);
      fixture.detectChanges();
      expect(cardButton()!.disabled).toBe(true);

      await typeName('   ');
      expect(cardButton()!.disabled).toBe(true);

      await typeName('Ada Lovelace');
      expect(cardButton()!.disabled).toBe(false);

      sdk.cardSessions[0].setValid(false);
      fixture.detectChanges();
      expect(cardButton()!.disabled).toBe(true);
    });

    it('creates a CARD payment at the click, then submits its order with the name', async () => {
      await readyCard('  Ada Lovelace ');
      cardButton()!.click();

      expect(createRequests).toHaveLength(1);
      expect(createRequests[0].method).toBe('CARD');
      expect(sdk.cardSessions[0].submits).toEqual([]);

      await answer(createRequests[0].response$, payment(1, 'CARD'));
      expect(sdk.cardSessions[0].submits[0]).toMatchObject({
        orderId: 'ORDER-1',
        name: 'Ada Lovelace',
      });
    });

    it.each([['POSSIBLE'], ['possible'], [undefined]])(
      'subscribes when the card succeeded with liabilityShift %s',
      async (liabilityShift) => {
        await readyCard();
        const submit = await payByCard();
        submit.resolve({ state: 'succeeded', liabilityShift });
        await update();

        expect(subscribeRequests).toHaveLength(1);
        expect(subscribeRequests[0].paymentId).toBe('payment-1');
      },
    );

    it.each([['NO'], ['no'], ['UNKNOWN'], ['Unknown']])(
      'does not subscribe when liabilityShift is %s',
      async (liabilityShift) => {
        await readyCard();
        const submit = await payByCard();
        submit.resolve({ state: 'succeeded', liabilityShift });
        await update();

        expect(subscribeRequests).toEqual([]);
        expect(alerts()).toEqual([CARD_BANK_MESSAGE]);
      },
    );

    it('says the payment was cancelled when the card check is cancelled', async () => {
      await readyCard();
      const submit = await payByCard();
      submit.resolve({ state: 'canceled' });
      await update();

      expect(subscribeRequests).toEqual([]);
      expect(alerts()).toEqual([PAY_CANCELLED_MESSAGE]);
    });

    it.each([['failed'], ['something-new']])(
      'says the card was not accepted when the state is %s',
      async (state) => {
        await readyCard();
        const submit = await payByCard();
        submit.resolve({ state });
        await update();

        expect(subscribeRequests).toEqual([]);
        expect(alerts()).toEqual([CARD_REFUSED_MESSAGE]);
      },
    );

    it('says the card was not accepted when submit throws', async () => {
      await readyCard();
      const submit = await payByCard();
      submit.reject(new Error('declined'));
      await update();

      expect(alerts()).toEqual([CARD_REFUSED_MESSAGE]);
    });

    it("shows our API's detail when creating the card payment fails", async () => {
      await readyCard();
      cardButton()!.click();
      await fail(createRequests[0].response$, problem(409, 'Card payment is switched off.'));

      expect(sdk.cardSessions[0].submits).toEqual([]);
      expect(alerts()).toEqual(['Card payment is switched off.']);
    });

    it('creates a new payment for a new attempt', async () => {
      await readyCard();
      (await payByCard(1)).resolve({ state: 'failed' });
      await update();
      (await payByCard(2)).resolve({ state: 'succeeded' });
      await update();

      expect(createRequests).toHaveLength(2);
      expect(sdk.cardSessions[0].submits.map((submit) => submit.orderId)).toEqual([
        'ORDER-1',
        'ORDER-2',
      ]);
      expect(subscribeRequests[0].paymentId).toBe('payment-2');
    });
  });

  describe('subscribing after an approval', () => {
    beforeEach(async () => {
      await open();
      await approveWithPayPal();
    });

    it('passes on a CONFIRMED booking and ends the attempt', async () => {
      await answer(subscribeRequests[0].response$, booking('CONFIRMED'));

      expect(booked.map((value) => value.status)).toEqual(['CONFIRMED']);
      expect(attempts).toEqual([true, false]);
      expect(failed).toEqual([]);
    });

    it.each([402, 404, 409])(
      "on %i passes on the API's detail, and is ready for a new attempt",
      async (status) => {
        await fail(subscribeRequests[0].response$, problem(status, `Refused with ${status}.`));

        expect(failed).toEqual([`Refused with ${status}.`]);
        expect(booked).toEqual([]);
        expect(attempts).toEqual([true, false]);
        expect(paypalButton()!.disabled).toBe(false);
        expect(tripsRequests).toEqual([]);
      },
    );

    it.each([0, 503, 504])(
      'on %i reads /me and passes on the booking that has this payment id',
      async (status) => {
        await fail(subscribeRequests[0].response$, problem(status));
        expect(tripsRequests).toHaveLength(1);

        await answer(tripsRequests[0], [
          myTrip('CANCELLED', 'payment-0'),
          myTrip('CONFIRMED', 'payment-1'),
        ]);

        expect(booked.map((value) => [value.status, value.paymentId])).toEqual([
          ['CONFIRMED', 'payment-1'],
        ]);
        expect(attempts).toEqual([true, false]);
      },
    );

    it.each([0, 503, 504])(
      'on %i with no booking on /me says it is not finished, and Try again sends the same payment',
      async (status) => {
        await fail(subscribeRequests[0].response$, problem(status));
        await answer(tripsRequests[0], [myTrip('CONFIRMED', 'payment-other')]);

        expect(alerts()).toEqual([
          'Your subscription is not finished. You have not been charged. Try again',
        ]);
        // The attempt stays open: no new payment until this one has an answer.
        expect(attempts).toEqual([true]);
        expect(paypalButton()!.disabled).toBe(true);

        button('Try again')!.click();
        fixture.detectChanges();
        expect(subscribeRequests).toHaveLength(2);
        expect(subscribeRequests[1].paymentId).toBe('payment-1');
        expect(createRequests).toHaveLength(1);

        await answer(subscribeRequests[1].response$, booking('CONFIRMED'));
        expect(booked).toHaveLength(1);
        expect(attempts).toEqual([true, false]);
      },
    );

    it('keeps Try again without the "not charged" sentence when /me fails too', async () => {
      await fail(subscribeRequests[0].response$, problem(504));
      await fail(tripsRequests[0], problem(503));

      expect(alerts()).toEqual(['Your subscription is not finished. Try again']);
    });

    it('shows another error here, and ends the attempt', async () => {
      await fail(subscribeRequests[0].response$, problem(400, 'Invalid body.'));

      expect(alerts()).toEqual(['Invalid body.']);
      expect(failed).toEqual([]);
      expect(attempts).toEqual([true, false]);
    });
  });

  describe('no PayPal window: Start again (fake timers)', () => {
    beforeEach(async () => {
      await open();
      // Real timers until here: the panel's setup awaits real promises.
      vi.useFakeTimers();
    });

    afterEach(() => {
      vi.useRealTimers();
    });

    function wait(ms: number): void {
      vi.advanceTimersByTime(ms);
      fixture.detectChanges();
    }

    /** Valid card fields and a name, without a real timer. */
    function readyCardNow(): void {
      sdk.cardSessions[0].setValid(true);
      nameInput().value = 'Ada Lovelace';
      nameInput().dispatchEvent(new Event('input'));
      fixture.detectChanges();
    }

    function startAgain(): HTMLButtonElement | null {
      return element().querySelector('.pay-status .pay-start-again');
    }

    /** Clicks PayPal and answers the payment of this attempt. */
    async function clickPayPal(n: number): Promise<void> {
      paypalButton()!.click();
      const request = createRequests.at(-1)!.response$;
      request.next(payment(n));
      request.complete();
      await Promise.resolve();
      fixture.detectChanges();
    }

    it('shows "No PayPal window? Start again" after 8 s of waiting for approval, and not before', async () => {
      await clickPayPal(1);

      wait(PAYPAL_STUCK_AFTER_MS - 1);
      expect(startAgain()).toBeNull();

      wait(1);
      expect(element().querySelector('.pay-stuck')?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
        'No PayPal window? Start again',
      );
      expect(element().querySelector('.pay-status')!.getAttribute('aria-live')).toBe('polite');
      expect(paypalButton()!.disabled).toBe(true);
    });

    it('starts again: destroys the session, makes a new one, ends the attempt and enables the buttons', async () => {
      readyCardNow();
      await clickPayPal(1);
      wait(PAYPAL_STUCK_AFTER_MS);
      const old = sdk.paypalSessions[0];

      startAgain()!.click();
      fixture.detectChanges();

      expect(old.destroyed).toBe(true);
      expect(sdk.paypalSessions).toHaveLength(2);
      expect(attempts).toEqual([true, false]);
      expect(startAgain()).toBeNull();
      expect(paypalButton()!.disabled).toBe(false);
      expect(cardButton()!.disabled).toBe(false);
      expect(alerts()).toEqual([]);

      // The next click uses the new session, with a new payment.
      paypalButton()!.click();
      expect(createRequests).toHaveLength(2);
      expect(sdk.paypalSessions[1].orders).toHaveLength(1);
      expect(old.orders).toHaveLength(1);
    });

    it('ignores a late onApprove of the old session: it never subscribes', async () => {
      await clickPayPal(1);
      wait(PAYPAL_STUCK_AFTER_MS);
      const old = sdk.paypalSessions[0];
      startAgain()!.click();
      fixture.detectChanges();

      old.callbacks.onApprove('ORDER-1');
      old.callbacks.onCancel();
      old.callbacks.onError();
      fixture.detectChanges();
      expect(subscribeRequests).toEqual([]);
      expect(alerts()).toEqual([]);

      // Not even during a new attempt on the new session.
      await clickPayPal(2);
      old.callbacks.onApprove('ORDER-2');
      old.callbacks.onApprove('ORDER-1');
      expect(subscribeRequests).toEqual([]);

      sdk.paypalSessions[1].callbacks.onApprove('ORDER-2');
      expect(subscribeRequests.map((request) => request.paymentId)).toEqual(['payment-2']);
    });

    it('hides the link as soon as onApprove arrives, so nobody starts again while we subscribe', async () => {
      await clickPayPal(1);
      wait(PAYPAL_STUCK_AFTER_MS);
      expect(startAgain()).not.toBeNull();

      sdk.paypalSessions[0].callbacks.onApprove('ORDER-1');
      fixture.detectChanges();

      expect(startAgain()).toBeNull();
      expect(subscribeRequests).toHaveLength(1);
      wait(60_000);
      expect(startAgain()).toBeNull();
      // Starting again now would do nothing either.
      fixture.componentInstance.startPayPalAgain();
      expect(sdk.paypalSessions).toHaveLength(1);
    });

    it('never shows the link when PayPal approves within 8 s', async () => {
      await clickPayPal(1);
      wait(3000);
      sdk.paypalSessions[0].callbacks.onApprove('ORDER-1');
      wait(60_000);

      expect(startAgain()).toBeNull();
    });

    it('never shows the link for a card attempt', async () => {
      readyCardNow();
      cardButton()!.click();
      wait(60_000);

      expect(startAgain()).toBeNull();
    });
  });

  describe('confirming a PENDING booking (fake timers)', () => {
    beforeEach(async () => {
      await open();
      await approveWithPayPal();
      // Real timers until here: the panel's setup awaits real promises.
      vi.useFakeTimers();
    });

    afterEach(() => {
      vi.useRealTimers();
    });

    /** Answers the last subscribe request, with no real timer in between. */
    function answerNow(status: BookingStatus): void {
      const request = subscribeRequests.at(-1)!.response$;
      request.next(booking(status));
      request.complete();
      fixture.detectChanges();
    }

    function wait(ms: number): void {
      vi.advanceTimersByTime(ms);
      fixture.detectChanges();
    }

    function confirmingText(): string | undefined {
      return element().querySelector('.pay-status .pay-confirming')?.textContent?.trim();
    }

    it('sends the same request again 3 s later, shows the confirming state, and is confirmed on the 2nd try', () => {
      answerNow('PENDING');

      expect(confirmingText()).toBe('Confirming your payment. This can take a few seconds.');
      expect(element().querySelector('.pay-status .spinner-border')).not.toBeNull();
      expect(element().querySelector('.pay-status')!.getAttribute('aria-live')).toBe('polite');
      expect(paypalButton()!.disabled).toBe(true);
      expect(cardButton()!.disabled).toBe(true);
      expect(booked).toEqual([]);
      expect(attempts).toEqual([true]);

      wait(2999);
      expect(subscribeRequests).toHaveLength(1);
      wait(1);
      expect(subscribeRequests).toHaveLength(2);
      expect(subscribeRequests[1]).toMatchObject({ travelId: 'travel-1', paymentId: 'payment-1' });

      answerNow('CONFIRMED');

      expect(booked.map((value) => value.status)).toEqual(['CONFIRMED']);
      expect(attempts).toEqual([true, false]);
      expect(confirmingText()).toBeUndefined();
      // One payment for the whole attempt.
      expect(createRequests).toHaveLength(1);
    });

    it('creates no new payment while it confirms, even on a click', () => {
      answerNow('PENDING');
      paypalButton()!.click();
      cardButton()!.click();
      wait(3000);

      expect(createRequests).toHaveLength(1);
      expect(subscribeRequests).toHaveLength(2);
    });

    it('passes on the PENDING booking after 5 resends that all answer PENDING', () => {
      answerNow('PENDING');
      for (let resend = 1; resend <= 5; resend++) {
        wait(3000);
        answerNow('PENDING');
      }
      wait(60_000);

      expect(subscribeRequests).toHaveLength(6);
      expect(new Set(subscribeRequests.map((request) => request.paymentId))).toEqual(
        new Set(['payment-1']),
      );
      expect(booked.map((value) => value.status)).toEqual(['PENDING']);
      expect(attempts).toEqual([true, false]);
      expect(confirmingText()).toBeUndefined();
      expect(createRequests).toHaveLength(1);
    });

    it("stops on a 402 during the resending and passes on the API's detail", () => {
      answerNow('PENDING');
      wait(3000);
      subscribeRequests[1].response$.error(problem(402, 'PayPal refused the payment.'));
      fixture.detectChanges();
      wait(60_000);

      expect(failed).toEqual(['PayPal refused the payment.']);
      expect(subscribeRequests).toHaveLength(2);
      expect(confirmingText()).toBeUndefined();
      expect(paypalButton()!.disabled).toBe(false);
    });

    it('stops on a 503 during the resending and reads /me, as without resending', () => {
      answerNow('PENDING');
      wait(3000);
      subscribeRequests[1].response$.error(problem(503));
      fixture.detectChanges();
      wait(60_000);

      expect(tripsRequests).toHaveLength(1);
      expect(subscribeRequests).toHaveLength(2);
      expect(confirmingText()).toBeUndefined();
    });

    it('sends nothing more when the panel is destroyed during the wait', () => {
      answerNow('PENDING');
      fixture.destroy();
      vi.advanceTimersByTime(60_000);

      expect(subscribeRequests).toHaveLength(1);
      expect(booked).toEqual([]);
    });

    it('sends nothing more when the travel changes during the wait', () => {
      answerNow('PENDING');
      fixture.componentRef.setInput('travel', travel({ id: 'travel-2' }));
      fixture.detectChanges();
      vi.advanceTimersByTime(60_000);

      expect(subscribeRequests).toHaveLength(1);
      expect(booked).toEqual([]);
    });
  });

  describe('clean up', () => {
    it('destroys the sessions with the panel, and ignores answers that arrive after', async () => {
      await open();
      await approveWithPayPal();
      const subscribe$ = subscribeRequests[0].response$;

      fixture.destroy();

      expect(sdk.paypalSessions[0].destroyed).toBe(true);
      expect(sdk.cardSessions[0].destroyed).toBe(true);
      expect(subscribe$.observed).toBe(false);
      expect(booked).toEqual([]);
    });

    it('destroys the sessions when the travel changes, and ignores the old PayPal window', async () => {
      await open();
      paypalButton()!.click();
      await answer(createRequests[0].response$, payment(1));
      const oldSession = sdk.paypalSessions[0];

      fixture.componentRef.setInput('travel', travel({ id: 'travel-2' }));
      fixture.detectChanges();
      expect(oldSession.destroyed).toBe(true);
      expect(sdk.cardSessions[0].destroyed).toBe(true);

      await answer(configRequests[1], CONFIG);
      await update();
      oldSession.callbacks.onApprove('ORDER-1');
      oldSession.callbacks.onCancel();
      await update();

      expect(subscribeRequests).toEqual([]);
      expect(alerts()).toEqual([]);
      expect(sdk.paypalSessions).toHaveLength(2);
    });

    it('ignores a config answer for the previous travel', async () => {
      create();
      fixture.componentRef.setInput('travel', travel({ id: 'travel-2' }));
      fixture.detectChanges();

      await answer(configRequests[0], CONFIG);
      expect(sdk.instances).toEqual([]);
    });
  });

  describe('accessibility', () => {
    beforeEach(async () => {
      await open();
    });

    it('labels the name input and every card field', () => {
      const label = element().querySelector('label[for="card-name"]');
      expect(label?.textContent?.trim()).toBe('Name on card');
      expect(nameInput().required).toBe(true);

      const fields = Array.from(element().querySelectorAll('.pay-card-field'));
      expect(fields.length).toBe(3);
      for (const field of fields) {
        // Its own fieldset (implicit role="group"), named by the legend.
        const group = field.parentElement!;
        expect(group.tagName).toBe('FIELDSET');
        expect(group.querySelector(':scope > legend')?.textContent?.trim()).toBeTruthy();
      }
    });

    it('puts errors in role="alert" and status changes in aria-live', async () => {
      paypalButton()!.click();
      fixture.detectChanges();

      const status = element().querySelector('.pay-status')!;
      expect(status.getAttribute('aria-live')).toBe('polite');
      expect(status.textContent).toContain('Processing your payment...');

      await answer(createRequests[0].response$, payment(1));
      sdk.paypalSessions[0].callbacks.onCancel();
      await update();
      expect(element().querySelector('.pay-message')?.getAttribute('role')).toBe('alert');
    });
  });
});
