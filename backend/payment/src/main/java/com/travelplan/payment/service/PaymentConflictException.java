package com.travelplan.payment.service;

/**
 * A rule says no to the payment. Answered with 409 (docs/contracts.md section
 * 5).
 */
public class PaymentConflictException extends RuntimeException {
    public PaymentConflictException(String message) {
        super(message);
    }
}
