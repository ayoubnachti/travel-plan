package com.travelplan.booking.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.travelplan.booking.booking.BookingRepository;
import com.travelplan.booking.booking.TravelCopyWriter;
import com.travelplan.booking.booking.TravelSeats;
import com.travelplan.booking.booking.TravelSeatsRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes {@code travel.deleted} (ADR-005, docs/contracts.md section 7): the
 * travel's bookings are kept and cancelled, and the travel is remembered as
 * deleted.
 * <p>
 * In one transaction: create the travel's {@code travel_seats} row if missing
 * and lock it (the same lock as subscribing, ADR-007, so a subscribe running at
 * the same time waits), cancel every active booking and set {@code booked} to
 * 0, then mark the travel copy deleted. Nothing is deleted: not the bookings,
 * not the seats row, not the copy. Once {@code travel} refuses to delete a
 * travel with active bookings there should be none to cancel, but a race can
 * leave one.
 * <p>
 * Idempotent: the event id is inserted in {@code processed_events} in the same
 * transaction as the work. RabbitMQ can deliver a message twice; the second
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
    private final TravelCopyWriter copies;
    private final TraceContextHandler traceContext;
    private final Clock clock;

    TravelDeletedListener(JsonMapper json, ProcessedEventRepository processedEvents, TravelSeatsRepository seats,
            BookingRepository bookings, TravelCopyWriter copies, TraceContextHandler traceContext, Clock clock) {
        this.json = json;
        this.processedEvents = processedEvents;
        this.seats = seats;
        this.bookings = bookings;
        this.copies = copies;
        this.traceContext = traceContext;
        this.clock = clock;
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
        UUID travelId = event.travelId();
        Instant now = clock.instant();
        // Always create and lock the row, even without bookings: a subscribe running
        // now waits, then sees the copy marked deleted.
        seats.insertIfMissing(travelId);
        TravelSeats row = seats.findByIdForUpdate(travelId).orElseThrow();
        // The bulk update keeps the persistence context: row stays managed, and
        // releaseAll() is written at commit.
        int cancelled = bookings.cancelActiveOfTravelNow(travelId, now);
        row.releaseAll();
        copies.markDeleted(travelId, now);
        log.info("travel.deleted {}: travel {} marked deleted, {} active booking(s) cancelled", event.eventId(),
                travelId, cancelled);
    }
}
