package com.travelplan.payment.payment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class PaymentMethodDtos {

    private PaymentMethodDtos() {
    }

    // enabled is a required Boolean: a missing or null value is a validation 400
    // (ADR-020), whatever Jackson's null-for-primitives setting is.
    public record CreatePaymentMethodRequest(@NotNull PaymentProvider provider,
            @NotBlank @Size(max = 100) String displayName, @NotNull Boolean enabled) {
    }

    public record UpdatePaymentMethodRequest(@NotBlank @Size(max = 100) String displayName, @NotNull Boolean enabled) {
    }

    public record PaymentMethodResponse(UUID id, PaymentProvider provider, String displayName, boolean available,
            boolean enabled, Instant createdAt, Instant updatedAt) {

        public static PaymentMethodResponse of(PaymentMethod method) {
            return new PaymentMethodResponse(method.getId(), method.getProvider(), method.getDisplayName(),
                    method.isAvailable(), method.isEnabled(), method.getCreatedAt(), method.getUpdatedAt());
        }
    }
}
