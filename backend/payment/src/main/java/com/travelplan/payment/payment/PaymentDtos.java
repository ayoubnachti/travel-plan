package com.travelplan.payment.payment;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Bodies of {@code /api/payments} (docs/contracts.md section 5). */
public final class PaymentDtos {

    private PaymentDtos() {
    }

    /**
     * An {@code amount} in the body is ignored: the price always comes from the
     * travel service.
     */
    public record CreatePaymentRequest(@NotNull UUID travelId, @NotNull PayMethod method) {
    }

    public record PaymentResponse(UUID id, UUID travelId, PayMethod method, BigDecimal amount, String currency,
            String paypalOrderId) {

        public static PaymentResponse of(Payment payment) {
            return new PaymentResponse(payment.getId(), payment.getTravelId(), payment.getMethod(), payment.getAmount(),
                    payment.getCurrency(), payment.getPaypalOrderId());
        }
    }

    /** What the pay screen needs. An empty {@code methods} means paying is off. */
    public record PaymentConfigResponse(String clientId, String currency, List<PayMethod> methods) {
    }
}
