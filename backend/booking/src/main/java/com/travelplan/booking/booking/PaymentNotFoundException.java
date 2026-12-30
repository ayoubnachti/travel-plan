package com.travelplan.booking.booking;

import java.util.UUID;

/**
 * A {@code paymentId} that does not exist or is not the caller's. Answered with
 * 404. The text for a payment that is someone else's is the same as payment's
 * own text for an unknown payment, so the answer does not tell them apart.
 */
public class PaymentNotFoundException extends RuntimeException {

    private PaymentNotFoundException(String detail) {
        super(detail);
    }

    /** Same text as payment's PaymentNotFoundException. */
    static PaymentNotFoundException unknown(UUID paymentId) {
        return new PaymentNotFoundException("Payment '" + paymentId + "' was not found.");
    }

    /** payment's own 404, with its {@code detail}. */
    static PaymentNotFoundException fromPayment(String detail) {
        return new PaymentNotFoundException(detail);
    }
}
