package com.travelplan.payment.paypal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The PayPal sandbox app ({@code travelplan.paypal.*}). {@code client-id} and
 * {@code client-secret} come from Vault ({@code secret/payment/paypal}), the
 * two URLs from application.yml.
 *
 * @param clientId
 *            public, sent to the browser by {@code GET /api/payments/config}
 * @param clientSecret
 *            never logged: {@link #toString()} hides it
 * @param baseUrl
 *            PayPal's REST API, {@code https://api-m.sandbox.paypal.com}
 * @param returnUrl
 *            where PayPal sends the buyer back after approving or cancelling
 */
@ConfigurationProperties("travelplan.paypal")
public record PayPalProperties(String clientId, String clientSecret, String baseUrl, String returnUrl) {

    /** A record prints every field: this one must not print the secret. */
    @Override
    public String toString() {
        return "PayPalProperties[clientId=" + clientId + ", clientSecret=***, baseUrl=" + baseUrl + ", returnUrl="
                + returnUrl + "]";
    }
}
