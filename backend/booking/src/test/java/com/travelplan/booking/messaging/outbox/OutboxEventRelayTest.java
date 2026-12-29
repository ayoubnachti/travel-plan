package com.travelplan.booking.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.travelplan.booking.event.RabbitConfig;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.mockito.ArgumentCaptor;

class OutboxEventRelayTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID AGGREGATE_ID = UUID.randomUUID();
    private static final String WORKER_ID = "test-worker";
    private static final String TRACEPARENT =
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private final OutboxEventClaimService claimService =
            org.mockito.Mockito.mock(OutboxEventClaimService.class);
    private final OutboxEventRepository repository =
            org.mockito.Mockito.mock(OutboxEventRepository.class);
    private final OutboxEventPublicationService publicationService =
            org.mockito.Mockito.mock(OutboxEventPublicationService.class);
    private final RabbitTemplate rabbitTemplate =
            org.mockito.Mockito.mock(RabbitTemplate.class);

    private final OutboxEventRelay relay =
            new OutboxEventRelay(claimService, repository, publicationService, rabbitTemplate);

    @Test
    void doesNothingWhenThereAreNoPendingEvents() {
        given(claimService.claimPendingEvents()).willReturn(List.of());

        relay.relayPendingEvents();

        verify(repository, never()).findClaimedEvents(any(), any());
        verify(rabbitTemplate, never()).convertAndSend(
                any(String.class), any(String.class), any(), any(MessagePostProcessor.class),
                any(CorrelationData.class));
    }

    @Test
    void marksEventPublishedAfterRabbitMqAcknowledgesIt() {
        OutboxEvent event = event(TRACEPARENT);
        given(claimService.claimPendingEvents()).willReturn(List.of(EVENT_ID));
        given(claimService.getWorkerId()).willReturn(WORKER_ID);
        given(repository.findClaimedEvents(eq(WORKER_ID), any())).willReturn(List.of(event));
        given(publicationService.markPublished(EVENT_ID, WORKER_ID)).willReturn(true);

        acknowledgeRabbitMessage(true);

        relay.relayPendingEvents();

        verify(publicationService).markPublished(EVENT_ID, WORKER_ID);
    }

    @Test
    void doesNotMarkEventPublishedWhenRabbitMqRejectsIt() {
        OutboxEvent event = event(TRACEPARENT);
        given(claimService.claimPendingEvents()).willReturn(List.of(EVENT_ID));
        given(claimService.getWorkerId()).willReturn(WORKER_ID);
        given(repository.findClaimedEvents(eq(WORKER_ID), any())).willReturn(List.of(event));

        acknowledgeRabbitMessage(false);

        relay.relayPendingEvents();

        verify(publicationService, never()).markPublished(any(), any());
    }

    @Test
    void doesNotMarkEventPublishedWhenLeaseHasExpired() {
        OutboxEvent event = event(TRACEPARENT);
        given(claimService.claimPendingEvents()).willReturn(List.of(EVENT_ID));
        given(claimService.getWorkerId()).willReturn(WORKER_ID);
        given(repository.findClaimedEvents(eq(WORKER_ID), any())).willReturn(List.of(event));
        given(publicationService.markPublished(EVENT_ID, WORKER_ID)).willReturn(false);

        acknowledgeRabbitMessage(true);

        relay.relayPendingEvents();

        verify(publicationService).markPublished(EVENT_ID, WORKER_ID);
    }

    @Test
    void addsMessageIdJsonContentTypeAndTraceparentHeaders() {
        OutboxEvent event = event(TRACEPARENT);
        given(claimService.claimPendingEvents()).willReturn(List.of(EVENT_ID));
        given(claimService.getWorkerId()).willReturn(WORKER_ID);
        given(repository.findClaimedEvents(eq(WORKER_ID), any())).willReturn(List.of(event));
        given(publicationService.markPublished(EVENT_ID, WORKER_ID)).willReturn(true);

        ArgumentCaptor<MessagePostProcessor> processorCaptor =
                ArgumentCaptor.forClass(MessagePostProcessor.class);

        acknowledgeRabbitMessage(true);

        relay.relayPendingEvents();

        verify(rabbitTemplate).convertAndSend(
                eq(RabbitConfig.BOOKING_EVENTS),
                eq(event.getEventType()),
                eq(event.getPayload()),
                processorCaptor.capture(),
                any(CorrelationData.class));

        Message message = new Message(new byte[0], new MessageProperties());
        Message processed = processorCaptor.getValue().postProcessMessage(message);

        assertThat(processed.getMessageProperties().getMessageId())
                .isEqualTo(EVENT_ID.toString());
        assertThat(processed.getMessageProperties().getContentType())
                .isEqualTo(MessageProperties.CONTENT_TYPE_JSON);
        assertThat(processed.getMessageProperties().getHeaders())
                .containsEntry("traceparent", TRACEPARENT);
    }

    @Test
    void doesNotAddTraceparentHeaderWhenItIsAbsent() {
        OutboxEvent event = event(null);

        Message message = new Message(new byte[0], new MessageProperties());

        Message processed = OutboxEventRelay.withHeaders(message, event);

        assertThat(processed.getMessageProperties().getHeaders())
                .doesNotContainKey("traceparent");
    }

    private void acknowledgeRabbitMessage(boolean ack) {
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);
            correlationData.getFuture().complete(
                    new CorrelationData.Confirm(ack, ack ? null : "test rejection"));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                eq(RabbitConfig.BOOKING_EVENTS),
                any(String.class),
                any(),
                any(MessagePostProcessor.class),
                any(CorrelationData.class));
    }

    private static OutboxEvent event(String traceparent) {
        return new OutboxEvent(
                EVENT_ID,
                AGGREGATE_ID,
                "booking.confirmed",
                "{\"eventId\":\"" + EVENT_ID + "\"}",
                traceparent);
    }
}
