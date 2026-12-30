package com.travelplan.booking.messaging.outbox;

import com.travelplan.booking.booking.Booking;
import com.travelplan.booking.messaging.outbox.BookingEvents.BookingEvent;
import com.travelplan.booking.messaging.outbox.BookingEvents.FeedbackEvent;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes booking and feedback events inside their caller's database
 * transaction.
 */
@Service
public class BookingOutboxService {
    static final String BOOKING_CONFIRMED = "booking.confirmed";
    static final String BOOKING_CANCELLED = "booking.cancelled";
    static final String FEEDBACK_SAVED = "feedback.saved";

    private final OutboxEventRepository repository;
    private final JsonMapper json;
    private final Tracer tracer;
    private final Propagator propagator;

    public BookingOutboxService(OutboxEventRepository repository, JsonMapper json, Tracer tracer,
            Propagator propagator) {
        this.repository = repository;
        this.json = json;
        this.tracer = tracer;
        this.propagator = propagator;
    }

    public void confirmed(Booking booking) {
        bookingEvent(BOOKING_CONFIRMED, booking);
    }

    public void cancelled(Booking booking) {
        bookingEvent(BOOKING_CANCELLED, booking);
    }

    public void feedbackSaved(UUID id, UUID travelId, UUID userId, int rating) {
        UUID eventId = UUID.randomUUID();
        String payload = json
                .writeValueAsString(new FeedbackEvent(eventId, Instant.now(), id, travelId, userId, rating));
        repository.save(new OutboxEvent(eventId, id, FEEDBACK_SAVED, payload, currentTraceparent()));
    }

    private void bookingEvent(String type, Booking booking) {
        UUID eventId = UUID.randomUUID();
        String payload = json.writeValueAsString(
                new BookingEvent(eventId, Instant.now(), booking.getId(), booking.getTravelId(), booking.getUserId()));
        repository.save(new OutboxEvent(eventId, booking.getId(), type, payload, currentTraceparent()));
    }

    private String currentTraceparent() {
        Span span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        Map<String, String> headers = new HashMap<>();
        propagator.inject(span.context(), headers, Map::put);
        return headers.get("traceparent");
    }
}
