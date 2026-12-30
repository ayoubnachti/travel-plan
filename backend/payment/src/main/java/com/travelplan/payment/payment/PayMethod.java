package com.travelplan.payment.payment;

/**
 * How a traveler pays (docs/contracts.md section 5). Its own enum, not
 * {@link PaymentProvider}: {@code STRIPE} in a payment request is a 400. Both
 * are processed by PayPal.
 */
public enum PayMethod {
    PAYPAL, CARD;

    /** The payment method record that switches this one on or off. */
    public PaymentProvider provider() {
        return PaymentProvider.valueOf(name());
    }
}
