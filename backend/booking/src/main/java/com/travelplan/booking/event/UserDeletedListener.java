package com.travelplan.booking.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.travelplan.booking.booking.BookingRepository;
import com.travelplan.booking.booking.TravelSeats;
import com.travelplan.booking.booking.TravelSeatsRepository;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes {@code user.deleted} (ADR-005, TP-16): deletes the user's bookings
 * and gives their places back.
 * <p>
 * For each travel the user is booked on, in travel id order: lock that travel's
 * {@code travel_seats} row (the same lock as adding a traveler, ADR-007),
 * delete the booking, and decrement {@code booked} only if a row was really
 * deleted. A missing seats row means the travel was deleted meanwhile and its
 * bookings with it: nothing to do. The sorted order means two consumers with
 * shared travels can't deadlock.
 * <p>
 * Idempotent like {@link TravelDeletedListener}: the event id goes into
 * {@code processed_events} in the same transaction. An error rolls everything
 * back; the message is retried, then dead-lettered.
 */
@Component
public class UserDeletedListener {

    private static final Logger log = LoggerFactory.getLogger(UserDeletedListener.class);

    private final JsonMapper json;
    private final ProcessedEventRepository processedEvents;
    private final TravelSeatsRepository seats;
    private final BookingRepository bookings;
    private final TraceContextHandler traceContext;

    UserDeletedListener(JsonMapper json, ProcessedEventRepository processedEvents, TravelSeatsRepository seats,
            BookingRepository bookings, TraceContextHandler traceContext) {
        this.json = json;
        this.processedEvents = processedEvents;
        this.seats = seats;
        this.bookings = bookings;
        this.traceContext = traceContext;
    }

    /** Body sent by user's outbox relay. {@code occurredAt} is not needed here. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record UserDeleted(UUID eventId, UUID userId) {
    }

    @RabbitListener(queues = RabbitConfig.USER_DELETED_QUEUE)
    @Transactional
    public void onUserDeleted(Message message) {
        io.micrometer.tracing.Span span = traceContext.continueTrace(message);
        traceContext.startAndCleanup(span, () -> process(message));
    }

    private void process(Message message) {
        UserDeleted event = json.readValue(message.getBody(), UserDeleted.class);
        if (event.eventId() == null || event.userId() == null) {
            throw new IllegalArgumentException("user.deleted without eventId or userId");
        }
        if (processedEvents.insertIfNew(event.eventId()) == 0) {
            log.info("user.deleted {} already handled: ignored", event.eventId());
            return;
        }
        int deleted = 0;
        for (UUID travelId : bookings.findTravelIdsOfUser(event.userId())) {
            Optional<TravelSeats> row = seats.findByIdForUpdate(travelId);
            if (row.isEmpty()) {
                continue;
            }
            if (bookings.deleteOfUserNow(travelId, event.userId()) == 1) {
                row.get().release();
                deleted++;
            }
        }
        log.info("user.deleted {}: user {} gone, {} booking(s) deleted", event.eventId(), event.userId(), deleted);
    }
}
