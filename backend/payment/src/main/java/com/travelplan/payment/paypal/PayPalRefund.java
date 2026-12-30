package com.travelplan.payment.paypal;

/** PayPal's answer to a refund: its id and status ({@code COMPLETED}, ...). */
public record PayPalRefund(String id, String status) {
}
