package com.travelplan.payment.paypal;

/**
 * What PayPal answered to one call (read order, capture, refund), without any
 * of our rules: the capture and refund tables live in
 * service/SettlementService. Never an exception, so a caller inside a database
 * transaction can save what it learned and commit.
 *
 * @param <T>
 *            the body of a 2xx answer
 */
public sealed interface PayPalAnswer<T> {

    /** 2xx with a body we could read. */
    record Ok<T>(T value) implements PayPalAnswer<T> {
    }

    /**
     * An error status. {@code issue} is the first {@code details[].issue} of
     * PayPal's error body ({@code ORDER_NOT_APPROVED}, ...), or null.
     */
    record HttpError<T>(int status, String issue, String debugId) implements PayPalAnswer<T> {
    }

    /**
     * No usable answer: timeout, no connection, no token, or a 2xx body we could
     * not read.
     */
    record NoAnswer<T>() implements PayPalAnswer<T> {
    }
}
