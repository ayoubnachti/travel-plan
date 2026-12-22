package com.travelplan.booking.booking;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

final class BookingDtos {

    private BookingDtos() {
    }

    /**
     * Without {@code userId}: subscribe myself. With it: an ADMIN adds a traveler.
     */
    record AddBookingRequest(@NotNull UUID travelId, UUID userId) {
    }

    /** A booking as in docs/contracts.md section 4. */
    record BookingResponse(UUID id, UUID travelId, UUID userId, Instant createdAt, BookingStatus status,
            BigDecimal amountPaid, PaidWith paidWith, UUID paymentId, Instant cancelledAt) {

        static BookingResponse of(Booking booking) {
            return new BookingResponse(booking.getId(), booking.getTravelId(), booking.getUserId(),
                    booking.getCreatedAt(), booking.getStatus(), booking.getAmountPaid(), booking.getPaidWith(),
                    booking.getPaymentId(), booking.getCancelledAt());
        }
    }
}
