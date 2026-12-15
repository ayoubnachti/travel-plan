package com.travelplan.booking.booking;

import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;

final class BookingDtos {

    private BookingDtos() {
    }

    record AddBookingRequest(@NotNull UUID travelId, @NotNull UUID userId) {
    }

    record BookingResponse(UUID id, UUID travelId, UUID userId, Instant createdAt) {

        static BookingResponse of(Booking booking) {
            return new BookingResponse(booking.getId(), booking.getTravelId(), booking.getUserId(),
                    booking.getCreatedAt());
        }
    }
}
