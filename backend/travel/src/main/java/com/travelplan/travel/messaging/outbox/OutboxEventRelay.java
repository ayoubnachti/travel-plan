package com.travelplan.travel.messaging.outbox;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OutboxEventRelay {

    private static final Logger log =
            LoggerFactory.getLogger(OutboxEventRelay.class);

    private static final String EXCHANGE = "travel.events";
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    private final OutboxEventClaimService claimService;
    private final OutboxEventRepository repository;
    private final OutboxEventPublicationService publicationService;
    private final RabbitTemplate rabbitTemplate;

    public OutboxEventRelay(
            OutboxEventClaimService claimService,
            OutboxEventRepository repository,
            OutboxEventPublicationService publicationService,
            RabbitTemplate rabbitTemplate) {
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

        List<OutboxEvent> events = repository.findClaimedEvents(
                claimService.getWorkerId(), Instant.now());

        for (OutboxEvent event : events) {
            publish(event);
        }
    }

    private void publish(OutboxEvent event) {
        CorrelationData correlationData =
                new CorrelationData(event.getId().toString());

        try {
            rabbitTemplate.convertAndSend(
                    EXCHANGE,
                    event.getEventType(),
                    event.getPayload(),
                    message -> addTraceparent(message, event.getTraceparent()),
                    correlationData);

            CorrelationData.Confirm confirm = correlationData.getFuture()
                    .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            if (!confirm.ack()) {
                log.warn("RabbitMQ rejected outbox event {}: {}",
                        event.getId(), confirm.reason());
                return;
            }

            if (correlationData.getReturned() != null) {
                log.warn("RabbitMQ returned outbox event {}",
                        event.getId());
                return;
            }

            boolean marked = publicationService.markPublished(
                    event.getId(), claimService.getWorkerId());

            if (!marked) {
                log.warn("Outbox event {} acknowledged but lease expired",
                        event.getId());
            }

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while waiting for confirmation of event {}",
                    event.getId(), exception);

        } catch (Exception exception) {
            log.error("Failed to publish outbox event {}",
                    event.getId(), exception);
        }
    }

    private Message addTraceparent(Message message, String traceparent) {
        if (traceparent != null && !traceparent.isBlank()) {
            message.getMessageProperties()
                    .setHeader("traceparent", traceparent);
        }
        return message;
    }
}
