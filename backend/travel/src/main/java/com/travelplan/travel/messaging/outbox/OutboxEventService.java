package com.travelplan.travel.messaging.outbox;

import com.travelplan.travel.domain.Travel;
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
 * Writes travel's events to the outbox table. Called inside the caller's
 * transaction (TravelService is {@code @Transactional}), so the row is saved
 * together with the change, or not at all (ADR-005).
 */
@Service
public class OutboxEventService {

    static final String TRAVEL_DELETED = "travel.deleted";
    private static final String TRACEPARENT = "traceparent";

    private final OutboxEventRepository outboxEventRepository;
    private final JsonMapper json;
    private final Tracer tracer;
    private final Propagator propagator;

    public OutboxEventService(OutboxEventRepository outboxEventRepository, JsonMapper json, Tracer tracer,
            Propagator propagator) {
        this.outboxEventRepository = outboxEventRepository;
        this.json = json;
        this.tracer = tracer;
        this.propagator = propagator;
    }

    public void recordTravelDeleted(Travel travel) {
        UUID eventId = UUID.randomUUID();
        TravelDeletedEvent event = new TravelDeletedEvent(eventId, travel.getId(), Instant.now());
        String payload = json.writeValueAsString(event);

        outboxEventRepository
                .save(new OutboxEvent(eventId, travel.getId(), TRAVEL_DELETED, payload, currentTraceparent()));
    }

    /**
     * W3C traceparent of the current request
     * ({@code 00-<trace id>-<span id>-<flags>}), written by the tracer's own
     * propagator so the format is always right. Null outside a request.
     */
    private String currentTraceparent() {
        Span span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        Map<String, String> headers = new HashMap<>();
        propagator.inject(span.context(), headers, Map::put);
        return headers.get(TRACEPARENT);
    }
}
