package com.travelplan.booking.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.travelplan.booking.booking.BookingRepository;
import com.travelplan.booking.booking.TravelSeatsRepository;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes {@code travel.deleted} (ADR-005): deletes that travel's bookings.
 * <p>
 * In one transaction: lock the travel's {@code travel_seats} row, delete its
 * bookings, delete the row. Since Flyway V2 the database no longer cascades, so
 * the listener deletes the bookings itself.
 * <p>
 * Idempotent: the event id is inserted in {@code processed_events} in the same
 * transaction as the delete. RabbitMQ can deliver a message twice; the second
 * time the insert does nothing and so does the handler. An error rolls both
 * back, and the message is retried, then dead-lettered (application.yml).
 */
@Component
public class TravelDeletedListener {

    private static final Logger log = LoggerFactory.getLogger(TravelDeletedListener.class);

    private final JsonMapper json;
    private final ProcessedEventRepository processedEvents;
    private final TravelSeatsRepository seats;
    private final BookingRepository bookings;
    private final TraceContextHandler traceContext;

    TravelDeletedListener(JsonMapper json, ProcessedEventRepository processedEvents, TravelSeatsRepository seats,
            BookingRepository bookings, TraceContextHandler traceContext) {
        this.json = json;
        this.processedEvents = processedEvents;
        this.seats = seats;
        this.bookings = bookings;
        this.traceContext = traceContext;
    }

    /**
     * Body sent by travel's outbox relay. {@code occurredAt} is not needed here.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TravelDeleted(UUID eventId, UUID travelId) {
    }

    @RabbitListener(queues = RabbitConfig.QUEUE)
    @Transactional
    public void onTravelDeleted(Message message) {
        io.micrometer.tracing.Span span = traceContext.continueTrace(message);
        traceContext.startAndCleanup(span, () -> process(message));
    }

    private void process(Message message) {
        TravelDeleted event = json.readValue(message.getBody(), TravelDeleted.class);
        if (event.eventId() == null || event.travelId() == null) {
            throw new IllegalArgumentException("travel.deleted without eventId or travelId");
        }
        if (processedEvents.insertIfNew(event.eventId()) == 0) {
            log.info("travel.deleted {} already handled: ignored", event.eventId());
            return;
        }
        // Same lock as adding a traveler (ADR-007): no booking can be added while we
        // delete. No row: the travel had no bookings, nothing to delete.
        if (seats.findByIdForUpdate(event.travelId()).isEmpty()) {
            log.info("travel.deleted {}: travel {} had no bookings", event.eventId(), event.travelId());
            return;
        }
        // The foreign key no longer cascades (Flyway V2): bookings first, then the row.
        // TP-103 step 3 replaces this: the bookings will be kept.
        int count = bookings.deleteByTravelIdNow(event.travelId());
        seats.deleteNow(event.travelId());
        log.info("travel.deleted {}: travel {} gone, {} booking(s) deleted", event.eventId(), event.travelId(), count);
    }
}
