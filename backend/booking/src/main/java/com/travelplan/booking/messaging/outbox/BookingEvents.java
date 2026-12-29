package com.travelplan.booking.messaging.outbox;

import java.time.Instant;
import java.util.UUID;

public final class BookingEvents {
    private BookingEvents() {
    }

    public record BookingEvent(UUID eventId, Instant occurredAt, UUID bookingId, UUID travelId, UUID userId) {
    }

    public record FeedbackEvent(UUID eventId, Instant occurredAt, UUID feedbackId, UUID travelId, UUID userId,
            int rating) {
    }
}
