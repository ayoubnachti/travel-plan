package com.travelplan.payment.paypal;

import com.travelplan.payment.payment.PayMethod;

/**
 * The parts of a PayPal order that payment reads.
 *
 * @param status
 *            the order's own status ({@code VOIDED}, {@code COMPLETED}, ...).
 *            Only used to spot a voided order: an order can be
 *            {@code COMPLETED} while its capture is {@code DECLINED}, so the
 *            money is decided by {@link #capture()}.
 * @param capture
 *            {@code purchase_units[0].payments.captures[0]}, or null
 * @param paidWith
 *            from the key of {@code payment_source}: {@code card} or
 *            {@code paypal}; null when missing or another key
 */
public record PayPalOrder(String id, String status, Capture capture, PayMethod paidWith) {

    /** One capture: its id and its status ({@code COMPLETED}, ...). */
    public record Capture(String id, String status) {
    }
}
