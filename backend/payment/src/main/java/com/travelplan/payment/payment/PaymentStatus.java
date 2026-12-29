package com.travelplan.payment.payment;

/**
 * Where a payment is (docs/payment-api.md, "Payment states").
 * <ul>
 * <li>{@code CREATED}: the PayPal order exists, no money has moved.</li>
 * <li>{@code CAPTURED}: the money is taken.</li>
 * <li>{@code REFUSED}: PayPal refused, or the order expired. Final.</li>
 * <li>{@code REFUNDED}: the money went back. Final.</li>
 * <li>{@code CLOSED}: cancelled before any capture. Final.</li>
 * </ul>
 */
public enum PaymentStatus {
    CREATED, CAPTURED, REFUSED, REFUNDED, CLOSED
}
