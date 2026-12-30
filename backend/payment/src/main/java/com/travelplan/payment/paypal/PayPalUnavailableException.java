package com.travelplan.payment.paypal;

/**
 * PayPal didn't answer usefully: timeout, no connection, an error status or an
 * answer without an order id. Answered with 503 (docs/contracts.md section 1).
 */
public class PayPalUnavailableException extends RuntimeException {

    public static final String MESSAGE = "PayPal is not available right now. Try again in a few seconds.";

    public PayPalUnavailableException(Throwable cause) {
        super(MESSAGE, cause);
    }
}
