package com.travelplan.booking.booking;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One row of My trips: a booking with booking's copy of its travel
 * ({@code travel_copies}). {@code travel} is null when booking has no copy with
 * details yet.
 */
record MyTrip(UUID id, UUID travelId, UUID userId, Instant createdAt, BookingStatus status, BigDecimal amountPaid,
        PaidWith paidWith, UUID paymentId, Instant cancelledAt, Travel travel, boolean travelDeleted) {

    /**
     * The travel block of {@code GET /api/bookings/me} (docs/contracts.md section
     * 4).
     */
    record Travel(String title, LocalDate startDate, LocalDate endDate, UUID managerId) {
    }

    boolean isActive() {
        return status == BookingStatus.PENDING || status == BookingStatus.CONFIRMED;
    }
}
