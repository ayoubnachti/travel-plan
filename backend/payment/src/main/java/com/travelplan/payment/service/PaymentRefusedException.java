package com.travelplan.payment.service;

/**
 * PayPal refused the payment, or its order expired. Answered with 402
 * (docs/contracts.md section 1): the payment can't be used again.
 */
public class PaymentRefusedException extends RuntimeException {

    public static final String MESSAGE = "The payment was refused. Start again with a new payment.";

    public PaymentRefusedException() {
        super(MESSAGE);
    }
}
