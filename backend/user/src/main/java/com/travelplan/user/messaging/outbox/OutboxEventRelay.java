package com.travelplan.user.messaging.outbox;

import com.travelplan.user.messaging.RabbitConfig;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Publishes outbox rows to {@code user.events} (ADR-005, docs/user-events.md).
 * Copy of travel's relay (TP-17).
 * <p>
 * Every replica runs it. A replica claims up to 20 unpublished rows for 60 s
 * ({@code FOR UPDATE SKIP LOCKED}), so two replicas never send the same row at
 * the same time. A row is marked published only after RabbitMQ confirms it and
 * did not return it; otherwise it stays and is sent again once the claim
 * expires. So a message can arrive twice, never zero times: booking dedupes on
 * {@code eventId}.
 */
@Component
public class OutboxEventRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxEventRelay.class);

    private static final String EXCHANGE = RabbitConfig.USER_EVENTS;
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    private final OutboxEventClaimService claimService;
    private final OutboxEventRepository repository;
    private final OutboxEventPublicationService publicationService;
    private final RabbitTemplate rabbitTemplate;

    public OutboxEventRelay(OutboxEventClaimService claimService, OutboxEventRepository repository,
            OutboxEventPublicationService publicationService, RabbitTemplate rabbitTemplate) {
        this.claimService = claimService;
        this.repository = repository;
        this.publicationService = publicationService;
        this.rabbitTemplate = rabbitTemplate;
    }

    @Scheduled(fixedDelayString = "${travelplan.outbox.relay.fixed-delay:1000}")
    public void relayPendingEvents() {
        List<UUID> eventIds = claimService.claimPendingEvents();

        if (eventIds.isEmpty()) {
            return;
        }

        List<OutboxEvent> events = repository.findClaimedEvents(claimService.getWorkerId(), Instant.now());

        for (OutboxEvent event : events) {
            publish(event);
        }
    }

    private void publish(OutboxEvent event) {
        CorrelationData correlationData = new CorrelationData(event.getId().toString());

        try {
            rabbitTemplate.convertAndSend(EXCHANGE, event.getEventType(), event.getPayload(),
                    message -> withHeaders(message, event), correlationData);

            CorrelationData.Confirm confirm = correlationData.getFuture().get(CONFIRM_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS);

            if (!confirm.ack()) {
                log.warn("RabbitMQ rejected outbox event {}: {}", event.getId(), confirm.reason());
                return;
            }

            if (correlationData.getReturned() != null) {
                log.warn("RabbitMQ returned outbox event {}", event.getId());
                return;
            }

            boolean marked = publicationService.markPublished(event.getId(), claimService.getWorkerId());

            if (!marked) {
                log.warn("Outbox event {} acknowledged but lease expired", event.getId());
            }

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while waiting for confirmation of event {}", event.getId(), exception);

        } catch (Exception exception) {
            log.error("Failed to publish outbox event {}", event.getId(), exception);
        }
    }

    /**
     * message_id = event id (contract), JSON content type, and the traceparent
     * saved with the row, so the trace continues in booking (ADR-012).
     */
    static Message withHeaders(Message message, OutboxEvent event) {
        MessageProperties properties = message.getMessageProperties();
        properties.setMessageId(event.getId().toString());
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        String traceparent = event.getTraceparent();
        if (traceparent != null && !traceparent.isBlank()) {
            properties.setHeader("traceparent", traceparent);
        }
        return message;
    }
}
