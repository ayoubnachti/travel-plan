package com.travelplan.payment.service;

public class PaymentMethodConflictException extends RuntimeException {
    public PaymentMethodConflictException(String message) {
        super(message);
    }
}
