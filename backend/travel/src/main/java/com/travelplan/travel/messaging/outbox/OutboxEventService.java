
package com.travelplan.travel.messaging.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelplan.travel.domain.Travel;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class OutboxEventService {

    private static final String TRAVEL_DELETED = "travel.deleted";

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final Tracer tracer;

    public OutboxEventService(OutboxEventRepository outboxEventRepository, ObjectMapper objectMapper, Tracer tracer) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.tracer = tracer;
    }

    public void recordTravelDeleted(Travel travel) {
        UUID eventId = UUID.randomUUID();

        TravelDeletedEvent event = new TravelDeletedEvent(eventId, travel.getId(), travel.getManagerId(),
                Instant.now());

        try {
            String payload = objectMapper.writeValueAsString(event);

            OutboxEvent outboxEvent = new OutboxEvent(eventId, travel.getId(), TRAVEL_DELETED, payload,
                    currentTraceparent());

            outboxEventRepository.save(outboxEvent);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize travel.deleted event.", exception);
        }
    }

    private String currentTraceparent() {
        Span span = tracer.currentSpan();

        if (span == null) {
            return null;
        }

        return span.context().traceId() + "-" + span.context().spanId() + "-"
                + (span.context().sampled() ? "01" : "00");
    }
}
