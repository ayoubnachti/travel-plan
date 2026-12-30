package com.travelplan.payment.payment;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Bodies of {@code /internal/payments/{id}/...} (docs/contracts.md section 5).
 */
public final class InternalPaymentDtos {

    private InternalPaymentDtos() {
    }

    /** {@code amount} is the travel's price when booking took the place. */
    public record CaptureRequest(@NotNull UUID bookingId, @NotNull UUID userId, @NotNull UUID travelId,
            @NotNull BigDecimal amount) {
    }

    /** Always {@code CAPTURED}. {@code paidWith} is what PayPal says was used. */
    public record CaptureResponse(PaymentStatus status, BigDecimal amount, String currency, PayMethod paidWith) {
    }

    public record RefundRequest(@NotNull UUID bookingId) {
    }

    /**
     * {@code REFUNDED} with the amount, or {@code CLOSED} with 0; both include the
     * payment currency.
     */
    public record RefundResponse(PaymentStatus status, BigDecimal amount, String currency) {
    }
}
