import { CurrencyPipe } from '@angular/common';
import {
  CUSTOM_ELEMENTS_SCHEMA,
  Component,
  DestroyRef,
  ElementRef,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { Subscription, distinctUntilChanged, firstValueFrom, map } from 'rxjs';

import { Booking } from '../../core/bookings/booking.models';
import { BookingsService } from '../../core/bookings/bookings.service';
import { CONFIRMING_MESSAGE, subscribeAndConfirm } from '../../core/bookings/confirm-booking';
import { noAnswer, notBooked } from '../../core/bookings/subscribe-result';
import { problemMessage } from '../../core/http/problem-message';
import { PayMethod, Payment } from '../../core/payments/payment.models';
import { PaymentsService } from '../../core/payments/payments.service';
import {
  CardResult,
  CardSession,
  PaySdk,
  PayPalButtonSession,
  PaypalSdkService,
} from '../../core/payments/paypal-sdk.service';
import { Travel } from '../../core/travels/travel.models';

export const PAY_OFF_MESSAGE = 'Online payment is switched off for now.';
export const PAY_FORM_FAILED_MESSAGE =
  'The payment form could not load. An ad blocker can cause this.';
export const PAY_CANCELLED_MESSAGE = 'Payment cancelled. You have not been charged.';
export const PAY_ERROR_MESSAGE = 'The payment did not go through. Try again.';
export const CARD_BANK_MESSAGE = 'Your bank could not confirm this card. Try another one.';
export const CARD_REFUSED_MESSAGE = 'The card was not accepted. Check it or try another one.';
export const CARD_UNAVAILABLE_MESSAGE = 'Card payment is not available.';
export const NOTHING_TO_PAY_WITH_MESSAGE = 'No way to pay is available here for now.';
export const NOT_FINISHED_MESSAGE = 'Your subscription is not finished.';
export const NOT_CHARGED_MESSAGE = 'You have not been charged.';
export const NOT_BOOKED_FALLBACK = 'The payment was not accepted. Try again.';
export const SUBSCRIBE_FAILED_FALLBACK = 'Unable to subscribe to this travel.';

/** How long a PayPal attempt waits for approval before "No PayPal window? Start again" shows. */
export const PAYPAL_STUCK_AFTER_MS = 8000;

type PanelState = 'loading' | 'off' | 'failed' | 'ready';

/** One click on a way to pay: one new payment (docs/contracts.md section 5). */
interface Attempt {
  method: PayMethod;
  /** `paying` until PayPal or the card form approves, then `subscribing`. */
  phase: 'paying' | 'subscribing';
  payment: Payment | null;
  /** Set when `POST /api/payments` failed, so PayPal's `onError` can show our API's detail. */
  createError?: unknown;
}

/** A subscribe that got no answer, and `/me` did not have it: Try again sends the same payment. */
interface Unfinished {
  paymentId: string;
  /** `false` when `/me` failed too: we don't know if the traveler was charged. */
  notCharged: boolean;
}

/**
 * Pays for a travel with PayPal or a card, then subscribes with the `paymentId`. Only this
 * component uses PayPal's custom elements. PayPal's callbacks run outside Angular, so they update
 * signals only.
 */
@Component({
  selector: 'app-pay-panel',
  imports: [CurrencyPipe],
  templateUrl: './pay-panel.html',
  styleUrl: './pay-panel.scss',
  schemas: [CUSTOM_ELEMENTS_SCHEMA],
})
export class PayPanel {
  private readonly paymentsService = inject(PaymentsService);
  private readonly bookingsService = inject(BookingsService);
  private readonly sdkService = inject(PaypalSdkService);

  readonly travel = input.required<Travel>();

  readonly offMessage = PAY_OFF_MESSAGE;
  readonly nothingMessage = NOTHING_TO_PAY_WITH_MESSAGE;
  readonly cardUnavailableMessage = CARD_UNAVAILABLE_MESSAGE;
  readonly notFinishedMessage = NOT_FINISHED_MESSAGE;
  readonly notChargedMessage = NOT_CHARGED_MESSAGE;

  /** `true` from the click until the attempt ends. The parent keeps this panel while it is open. */
  readonly attemptChange = output<boolean>();
  /** The booking after a subscribe: `CONFIRMED`, or `PENDING` when the payment's result is not known. */
  readonly booked = output<Booking>();
  /** 402, 404 or 409: the message to show. The parent reloads the places and `/me`. */
  readonly failed = output<string>();

  readonly state = signal<PanelState>('loading');
  readonly loadError = signal('');
  readonly methods = signal<PayMethod[]>([]);
  readonly paypalReady = signal(false);
  readonly cardUnavailable = signal(false);
  readonly cardFieldsValid = signal(false);
  /** The name on card: our own input, the one place it lives before `submit`. */
  readonly cardName = signal('');
  /** A request of the attempt is on its way. */
  readonly busy = signal(false);
  readonly message = signal('');
  readonly unfinished = signal<Unfinished | null>(null);
  /** booking answered `PENDING`: the same request is sent again by itself. */
  readonly confirming = signal(false);
  readonly confirmingMessage = CONFIRMING_MESSAGE;
  /** A PayPal attempt has waited 8 s for approval: offer to start again. */
  readonly paypalStuck = signal(false);

  readonly cardOffered = computed(() => this.methods().includes('CARD'));
  /** Both ways to pay are off while an attempt runs, and while it waits on Try again. */
  readonly locked = computed(() => this.busy() || this.unfinished() !== null);
  readonly canPayByCard = computed(
    () =>
      !this.locked() &&
      this.cardSession() !== null &&
      this.cardFieldsValid() &&
      this.cardName().trim() !== '',
  );
  readonly nothingToPayWith = computed(
    () => !this.paypalReady() && (!this.cardOffered() || this.cardUnavailable()),
  );

  private readonly cardSession = signal<CardSession | null>(null);
  private readonly cardNumber = viewChild<ElementRef<HTMLElement>>('cardNumber');
  private readonly cardExpiry = viewChild<ElementRef<HTMLElement>>('cardExpiry');
  private readonly cardCvv = viewChild<ElementRef<HTMLElement>>('cardCvv');
  private cardMounted = false;

  private paypalSession: PayPalButtonSession | null = null;
  private sdk: PaySdk | null = null;
  private paypalStuckTimer: ReturnType<typeof setTimeout> | null = null;
  private attempt: Attempt | null = null;
  private requests = new Subscription();
  /** Bumped when the travel changes or the panel goes: older answers are ignored. */
  private generation = 0;

  constructor() {
    toObservable(this.travel)
      .pipe(
        map((travel) => travel.id),
        distinctUntilChanged(),
        takeUntilDestroyed(),
      )
      .subscribe(() => void this.setup());

    // PayPal's card fields go into our containers once both exist.
    effect(() => {
      const session = this.cardSession();
      const number = this.cardNumber()?.nativeElement;
      const expiry = this.cardExpiry()?.nativeElement;
      const cvv = this.cardCvv()?.nativeElement;
      if (!session || !number || !expiry || !cvv || this.cardMounted) {
        return;
      }
      this.cardMounted = true;
      try {
        session.mount({ number, expiry, cvv });
      } catch {
        this.dropCard();
      }
    });

    inject(DestroyRef).onDestroy(() => this.teardown());
  }

  retry(): void {
    if (this.state() === 'failed') {
      void this.setup();
    }
  }

  /** In the click, with no `await` before `start`: else the browser blocks PayPal's window. */
  payWithPayPal(): void {
    const session = this.paypalSession;
    const started = session ? this.begin('PAYPAL') : null;
    if (!session || !started) {
      return;
    }
    const order = started.created.then((payment) => ({ orderId: payment.paypalOrderId }));
    // PayPal reads the rejection itself; this only keeps it from counting as unhandled.
    order.catch(() => undefined);
    session.start(order).catch(() => this.paypalError(started.attempt));
    this.waitForPayPalApproval(started.attempt);
  }

  /**
   * "No PayPal window? Start again": PayPal opened no window, or it is lost. Destroys the session
   * and makes a new one, so any later callback of the old one is ignored and never subscribes,
   * then ends the attempt: the buttons are on again, and the next click creates a new payment.
   */
  startPayPalAgain(): void {
    const attempt = this.attempt;
    const sdk = this.sdk;
    if (!this.paypalStuck() || !sdk || attempt?.method !== 'PAYPAL' || attempt.phase !== 'paying') {
      return;
    }
    const old = this.paypalSession;
    this.paypalSession = null;
    try {
      old?.destroy();
    } catch {
      // Already broken: the new session replaces it anyway.
    }
    this.paypalReady.set(false);
    this.createPayPalSession(sdk, this.generation);
    this.close(attempt);
  }

  payWithCard(): void {
    const session = this.cardSession();
    if (!session || !this.canPayByCard()) {
      return;
    }
    const name = this.cardName().trim();
    const started = this.begin('CARD');
    if (!started) {
      return;
    }
    const { attempt, created } = started;
    created.then(
      (payment) =>
        session.submit(payment.paypalOrderId, name).then(
          (result) => this.cardResult(attempt, result),
          () => this.end(attempt, CARD_REFUSED_MESSAGE),
        ),
      (error: unknown) => this.end(attempt, problemMessage(error, PAY_ERROR_MESSAGE)),
    );
  }

  /** Sends the same `paymentId` again: nobody pays twice. */
  tryAgain(): void {
    const unfinished = this.unfinished();
    const attempt = this.attempt;
    if (!unfinished || !attempt || this.busy()) {
      return;
    }
    this.subscribeWith(attempt, unfinished.paymentId);
  }

  private async setup(): Promise<void> {
    this.teardown();
    const generation = this.generation;
    const stale = () => generation !== this.generation;
    this.state.set('loading');
    this.loadError.set('');
    this.methods.set([]);
    this.paypalReady.set(false);
    this.cardUnavailable.set(false);
    this.cardFieldsValid.set(false);
    this.message.set('');
    this.unfinished.set(null);
    this.busy.set(false);

    let sdk: PaySdk;
    let methods: PayMethod[];
    try {
      const config = await firstValueFrom(this.paymentsService.config());
      if (stale()) {
        return;
      }
      methods = config.methods.filter((method) => method === 'PAYPAL' || method === 'CARD');
      if (!methods.length) {
        this.state.set('off');
        return;
      }
      try {
        sdk = await this.sdkService.createInstance(config.clientId, methods);
      } catch {
        if (!stale()) {
          this.fail(PAY_FORM_FAILED_MESSAGE);
        }
        return;
      }
    } catch (error: unknown) {
      if (!stale()) {
        this.fail(problemMessage(error, PAY_FORM_FAILED_MESSAGE));
      }
      return;
    }
    if (stale()) {
      return;
    }
    this.sdk = sdk;

    if (methods.includes('PAYPAL')) {
      // If the check itself fails, the button stays: PayPal says no when it is clicked.
      const eligible = await sdk.paypalEligible().catch(() => true);
      if (stale()) {
        return;
      }
      if (eligible) {
        this.createPayPalSession(sdk, generation);
      }
    }
    this.methods.set(methods);
    if (methods.includes('CARD')) {
      // Card fields can be missing from the eligibility answer: only a failed session hides them.
      this.createCardSession(sdk, generation);
    }
    this.state.set('ready');
  }

  private fail(message: string): void {
    this.loadError.set(message);
    this.state.set('failed');
  }

  private createPayPalSession(sdk: PaySdk, generation: number): void {
    let session: PayPalButtonSession | null = null;
    // Only the current session's callbacks count: after Start again, the old one's are ignored.
    const current = () =>
      generation === this.generation && session !== null && this.paypalSession === session
        ? this.attempt
        : null;
    try {
      session = sdk.createPayPalSession({
        onApprove: (orderId) => {
          const attempt = current();
          const payment = attempt?.payment;
          if (
            attempt?.method === 'PAYPAL' &&
            attempt.phase === 'paying' &&
            payment?.paypalOrderId === orderId
          ) {
            // No Start again while we subscribe.
            this.stopWaitingForPayPal();
            this.subscribeWith(attempt, payment.id);
          }
        },
        onCancel: () => {
          const attempt = current();
          if (attempt?.method === 'PAYPAL' && attempt.phase === 'paying') {
            this.end(attempt, PAY_CANCELLED_MESSAGE);
          }
        },
        onError: () => {
          const attempt = current();
          if (attempt) {
            this.paypalError(attempt);
          }
        },
      });
      this.paypalSession = session;
      this.paypalReady.set(true);
    } catch {
      this.paypalSession = null;
    }
  }

  private waitForPayPalApproval(attempt: Attempt): void {
    this.stopWaitingForPayPal();
    this.paypalStuckTimer = setTimeout(() => {
      this.paypalStuckTimer = null;
      if (this.attempt === attempt && attempt.phase === 'paying') {
        this.paypalStuck.set(true);
      }
    }, PAYPAL_STUCK_AFTER_MS);
  }

  private stopWaitingForPayPal(): void {
    if (this.paypalStuckTimer !== null) {
      clearTimeout(this.paypalStuckTimer);
      this.paypalStuckTimer = null;
    }
    this.paypalStuck.set(false);
  }

  private createCardSession(sdk: PaySdk, generation: number): void {
    try {
      const session = sdk.createCardSession();
      session.onValidityChange((valid) => {
        if (generation === this.generation) {
          this.cardFieldsValid.set(valid);
        }
      });
      this.cardSession.set(session);
    } catch {
      this.cardUnavailable.set(true);
    }
  }

  private dropCard(): void {
    try {
      this.cardSession()?.destroy();
    } catch {
      // Already broken: nothing more to clean.
    }
    this.cardSession.set(null);
    this.cardUnavailable.set(true);
  }

  /** Creates the payment at the click. `null` when an attempt already runs. */
  private begin(method: PayMethod): { attempt: Attempt; created: Promise<Payment> } | null {
    if (this.locked() || this.state() !== 'ready' || this.attempt) {
      return null;
    }
    const attempt: Attempt = { method, phase: 'paying', payment: null };
    this.attempt = attempt;
    this.message.set('');
    this.busy.set(true);
    this.attemptChange.emit(true);

    const travelId = this.travel().id;
    const created = new Promise<Payment>((resolve, reject) => {
      this.requests.add(
        this.paymentsService.create(travelId, method).subscribe({
          next: (payment) => {
            attempt.payment = payment;
            resolve(payment);
          },
          error: (error: unknown) => {
            attempt.createError = error;
            reject(error);
          },
        }),
      );
    });
    return { attempt, created };
  }

  private paypalError(attempt: Attempt): void {
    if (this.attempt !== attempt || attempt.phase !== 'paying') {
      return;
    }
    this.end(
      attempt,
      attempt.createError === undefined
        ? PAY_ERROR_MESSAGE
        : problemMessage(attempt.createError, PAY_ERROR_MESSAGE),
    );
  }

  private cardResult(attempt: Attempt, result: CardResult): void {
    if (this.attempt !== attempt || !attempt.payment) {
      return;
    }
    if (result.state === 'succeeded') {
      const shift = result.liabilityShift?.toUpperCase();
      if (shift === 'NO' || shift === 'UNKNOWN') {
        this.end(attempt, CARD_BANK_MESSAGE);
      } else {
        this.subscribeWith(attempt, attempt.payment.id);
      }
    } else if (result.state === 'canceled') {
      this.end(attempt, PAY_CANCELLED_MESSAGE);
    } else {
      this.end(attempt, CARD_REFUSED_MESSAGE);
    }
  }

  /** `POST /api/bookings` with the approved payment (docs/contracts.md section 4). */
  private subscribeWith(attempt: Attempt, paymentId: string): void {
    attempt.phase = 'subscribing';
    this.busy.set(true);
    this.unfinished.set(null);
    this.message.set('');

    const travelId = this.travel().id;
    this.requests.add(
      subscribeAndConfirm(() => this.bookingsService.subscribe(travelId, paymentId)).subscribe({
        next: ({ booking, final }) => {
          if (this.attempt !== attempt) {
            return;
          }
          // PENDING: the same request goes again by itself; busy keeps every pay button off.
          this.confirming.set(!final);
          if (final) {
            this.close(attempt);
            this.booked.emit(booking);
          }
        },
        error: (error: unknown) => {
          if (this.attempt !== attempt) {
            return;
          }
          this.confirming.set(false);
          if (notBooked(error)) {
            this.close(attempt);
            this.failed.emit(problemMessage(error, NOT_BOOKED_FALLBACK));
          } else if (noAnswer(error)) {
            this.checkMyTrips(attempt, paymentId);
          } else {
            this.end(attempt, problemMessage(error, SUBSCRIBE_FAILED_FALLBACK));
          }
        },
      }),
    );
  }

  /** After no answer: a booking with this `paymentId` on `/me` says what happened. */
  private checkMyTrips(attempt: Attempt, paymentId: string): void {
    this.requests.add(
      this.bookingsService.myTrips().subscribe({
        next: (trips) => {
          if (this.attempt !== attempt) {
            return;
          }
          const booking = trips.find(
            (trip) => trip.paymentId === paymentId && trip.status !== 'CANCELLED',
          );
          if (booking) {
            this.close(attempt);
            this.booked.emit(booking);
          } else {
            this.waitForTryAgain({ paymentId, notCharged: true });
          }
        },
        error: () => {
          if (this.attempt === attempt) {
            this.waitForTryAgain({ paymentId, notCharged: false });
          }
        },
      }),
    );
  }

  /** The attempt stays open, so the parent keeps this panel, until Try again gets an answer. */
  private waitForTryAgain(unfinished: Unfinished): void {
    this.unfinished.set(unfinished);
    this.busy.set(false);
  }

  /** Ends the attempt with a message: ready for a new attempt, with a new payment. */
  private end(attempt: Attempt, message: string): void {
    if (this.attempt === attempt) {
      this.close(attempt);
      this.message.set(message);
    }
  }

  private close(attempt: Attempt): void {
    if (this.attempt !== attempt) {
      return;
    }
    this.attempt = null;
    this.stopWaitingForPayPal();
    this.busy.set(false);
    this.confirming.set(false);
    this.unfinished.set(null);
    this.attemptChange.emit(false);
  }

  /** Destroys PayPal's sessions and drops every answer still on its way. */
  private teardown(): void {
    this.generation++;
    this.requests.unsubscribe();
    this.requests = new Subscription();
    this.attempt = null;
    this.stopWaitingForPayPal();
    this.sdk = null;
    this.confirming.set(false);
    try {
      this.paypalSession?.destroy();
    } catch {
      // Nothing more to clean.
    }
    this.paypalSession = null;
    try {
      this.cardSession()?.destroy();
    } catch {
      // Nothing more to clean.
    }
    this.cardSession.set(null);
    this.cardMounted = false;
  }
}
