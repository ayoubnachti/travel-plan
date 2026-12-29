package com.travelplan.booking.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.travelplan.booking.booking.BookingRepository;
import com.travelplan.booking.booking.TravelCopyWriter;
import com.travelplan.booking.booking.TravelSeats;
import com.travelplan.booking.booking.TravelSeatsRepository;
import com.travelplan.booking.feedback.FeedbackDataRetentionService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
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
 * Consumes {@code user.deleted} (ADR-005, docs/contracts.md section 7): the
 * user's upcoming bookings are cancelled without a refund, their places freed,
 * and all the user's bookings stay with {@code user_id} null.
 * <p>
 * For each travel the user has an active booking on, in travel id order: lock
 * that travel's {@code travel_seats} row (the same lock as subscribing,
 * ADR-007). If the travel is upcoming, cancel the booking and give one place
 * back, only if a row really changed. "Upcoming" is read from the travel copy,
 * because a listener has no token to call {@code travel}: a start date today or
 * later, or no copy with details (a deleted user must not keep a place). A
 * travel that already started keeps its {@code CONFIRMED} booking, without a
 * user. Then every booking of the user, cancelled ones included, loses its
 * {@code user_id}. The sorted order means two consumers with shared travels
 * can't deadlock.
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
    private final TravelCopyWriter copies;
    private final TraceContextHandler traceContext;
    private final Clock clock;
    private final FeedbackDataRetentionService feedbackDataRetention;

    UserDeletedListener(JsonMapper json, ProcessedEventRepository processedEvents, TravelSeatsRepository seats,
            BookingRepository bookings, TravelCopyWriter copies, TraceContextHandler traceContext, Clock clock,
            FeedbackDataRetentionService feedbackDataRetention) {
        this.json = json;
        this.processedEvents = processedEvents;
        this.seats = seats;
        this.bookings = bookings;
        this.copies = copies;
        this.traceContext = traceContext;
        this.clock = clock;
        this.feedbackDataRetention = feedbackDataRetention;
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
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock);
        int cancelled = 0;
        for (UUID travelId : bookings.findTravelIdsOfUser(event.userId())) {
            // Every booking has a seats row (foreign key) and it is never deleted:
            // the empty case is only a guard.
            Optional<TravelSeats> row = seats.findByIdForUpdate(travelId);
            if (row.isEmpty() || !upcoming(travelId, today)) {
                continue;
            }
            // The bulk update keeps the persistence context: row stays managed, and
            // release() is written at commit.
            if (bookings.cancelActiveOfUserNow(travelId, event.userId(), now) == 1) {
                row.get().release();
                cancelled++;
            }
        }
        int kept = bookings.removeUserNow(event.userId());
        feedbackDataRetention.anonymizeUser(event.userId());
        log.info("user.deleted {}: user {} gone, {} booking(s) cancelled, {} kept without a user", event.eventId(),
                event.userId(), cancelled, kept);
    }

    /** Starts today or later, or unknown (no copy with details). */
    private boolean upcoming(UUID travelId, LocalDate today) {
        return copies.startDate(travelId).map(start -> !start.isBefore(today)).orElse(true);
    }
}
