package com.travelplan.booking.booking;

/**
 * The refund before a cancel did not go through: nothing was cancelled.
 * Answered with 503 (docs/contracts.md section 4); sending the cancel again is
 * safe, payment refunds once.
 */
public class RefundFailedException extends RuntimeException {

    public static final String MESSAGE = "The refund did not go through. Nothing was cancelled: try again.";

    public RefundFailedException() {
        super(MESSAGE);
    }
}
