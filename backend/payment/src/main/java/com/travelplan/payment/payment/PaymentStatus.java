package com.travelplan.payment.payment;

/**
 * Where a payment is. Step 1 of TP-105 only creates {@code CREATED}: the PayPal
 * order exists, no money has moved.
 */
public enum PaymentStatus {
    CREATED, CAPTURED, REFUSED, REFUNDED, CLOSED
}
