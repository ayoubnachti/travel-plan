package com.travelplan.payment.service;

import java.util.UUID;

public class PaymentMethodNotFoundException extends RuntimeException {
    public PaymentMethodNotFoundException(UUID id) {
        super("Payment method '" + id + "' was not found.");
    }
}
