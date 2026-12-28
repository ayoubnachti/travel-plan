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

    /**
     * A row of {@code GET /api/bookings/me}: a booking with two more fields.
     * {@code travel} is null when booking has no copy of the travel yet.
     */
    record MyTripResponse(UUID id, UUID travelId, UUID userId, Instant createdAt, BookingStatus status,
            BigDecimal amountPaid, PaidWith paidWith, UUID paymentId, Instant cancelledAt, boolean canCancel,
            MyTrip.Travel travel) {

        static MyTripResponse of(BookingService.MyTripView view) {
            MyTrip t = view.trip();
            return new MyTripResponse(t.id(), t.travelId(), t.userId(), t.createdAt(), t.status(), t.amountPaid(),
                    t.paidWith(), t.paymentId(), t.cancelledAt(), view.canCancel(), t.travel());
        }
    }

    /** {@code GET /internal/bookings/active}. */
    record ActiveCountResponse(long active) {
    }
}
