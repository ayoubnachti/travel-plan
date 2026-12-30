package com.travelplan.booking.booking;

/**
 * payment answered 402: PayPal refused the payment. The booking was deleted and
 * its place freed. Answered with 402 (docs/contracts.md section 1, used only
 * for this).
 */
public class PaymentRefusedException extends RuntimeException {

    public static final String MESSAGE = "The payment was refused. Start again with a new payment.";

    public PaymentRefusedException(String detail) {
        super(detail == null || detail.isBlank() ? MESSAGE : detail);
    }
}
