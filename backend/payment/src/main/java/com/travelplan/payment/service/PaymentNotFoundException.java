package com.travelplan.payment.service;

import java.util.UUID;

/** Unknown payment, or not this user's. Answered with 404. */
public class PaymentNotFoundException extends RuntimeException {
    public PaymentNotFoundException(UUID id) {
        super("Payment '" + id + "' was not found.");
    }
}
