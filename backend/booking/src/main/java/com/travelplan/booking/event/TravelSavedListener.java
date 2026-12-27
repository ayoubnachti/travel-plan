package com.travelplan.booking.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.travelplan.booking.booking.TravelCopy;
import com.travelplan.booking.booking.TravelCopyWriter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes {@code travel.saved} (docs/contracts.md section 7): keeps booking's
 * copy of the travel ({@code travel_copies}) up to date for My trips and the
 * statistics. The booking rules never read the copy: they ask travel.
 * <p>
 * In one transaction: the event id is inserted in {@code processed_events},
 * then {@link TravelCopyWriter#save} applies the version rule (same or higher
 * replaces the copy, lower is ignored) and "deleted wins", in one statement on
 * one row. No seats lock: subscribing locks the seats row before it writes the
 * copy, and this is a single statement.
 * <p>
 * A message without one of the fields the copy needs is broken: it throws, is
 * retried, then dead-lettered to {@code booking.travel-saved.dlq}
 * (application.yml). No field ever gets a default. An older version or a
 * deleted travel is not an error: it is logged and the message is done.
 */
@Component
public class TravelSavedListener {

    private static final Logger log = LoggerFactory.getLogger(TravelSavedListener.class);

    private final JsonMapper json;
    private final ProcessedEventRepository processedEvents;
    private final TravelCopyWriter copies;
    private final TraceContextHandler traceContext;

    TravelSavedListener(JsonMapper json, ProcessedEventRepository processedEvents, TravelCopyWriter copies,
            TraceContextHandler traceContext) {
        this.json = json;
        this.processedEvents = processedEvents;
        this.copies = copies;
        this.traceContext = traceContext;
    }

    /**
     * The fields of the body that the copy needs; the others (description, lists,
     * occurredAt...) are ignored. Boxed numbers on purpose: a missing
     * {@code version} or {@code capacity} stays {@code null} and is refused,
     * instead of being read as 0. A price or a version of 0 is valid.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TravelSaved(UUID eventId, UUID travelId, Long version, String title, LocalDate startDate, LocalDate endDate,
            BigDecimal price, Integer capacity, UUID managerId) {

        List<String> missingFields() {
            List<String> missing = new ArrayList<>();
            addIfNull(missing, "eventId", eventId);
            addIfNull(missing, "travelId", travelId);
            addIfNull(missing, "version", version);
            addIfNull(missing, "title", title);
            addIfNull(missing, "startDate", startDate);
            addIfNull(missing, "endDate", endDate);
            addIfNull(missing, "price", price);
            addIfNull(missing, "capacity", capacity);
            addIfNull(missing, "managerId", managerId);
            return missing;
        }

        private static void addIfNull(List<String> missing, String name, Object value) {
            if (value == null) {
                missing.add(name);
            }
        }
    }

    @RabbitListener(queues = RabbitConfig.TRAVEL_SAVED_QUEUE)
    @Transactional
    public void onTravelSaved(Message message) {
        io.micrometer.tracing.Span span = traceContext.continueTrace(message);
        traceContext.startAndCleanup(span, () -> process(message));
    }

    private void process(Message message) {
        TravelSaved event = json.readValue(message.getBody(), TravelSaved.class);
        List<String> missing = event.missingFields();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("travel.saved without " + String.join(", ", missing));
        }
        if (processedEvents.insertIfNew(event.eventId()) == 0) {
            log.info("travel.saved {} already handled: ignored", event.eventId());
            return;
        }
        int written = copies.save(new TravelCopy(event.travelId(), event.version(), event.title(), event.startDate(),
                event.endDate(), event.price(), event.capacity(), event.managerId()));
        if (written == 0) {
            log.info("travel.saved {}: travel {} version {} not applied: older version or deleted travel",
                    event.eventId(), event.travelId(), event.version());
        } else {
            log.info("travel.saved {}: travel {} copy saved at version {}", event.eventId(), event.travelId(),
                    event.version());
        }
    }
}
