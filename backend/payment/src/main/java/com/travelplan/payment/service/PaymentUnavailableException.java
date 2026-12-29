package com.travelplan.payment.service;

/**
 * The result is not known yet: another request holds the payment, or PayPal is
 * still processing it. Answered with 503; sending it again is safe.
 */
public class PaymentUnavailableException extends RuntimeException {

    public static final String BUSY = "This payment is being processed. Try again in a few seconds.";
    public static final String PAYPAL_PROCESSING = "PayPal is still processing this payment. Try again later.";

    public PaymentUnavailableException(String message) {
        super(message);
    }
}
