package com.travelplan.travel.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

@ExtendWith(MockitoExtension.class)
class OutboxEventRelayTest {

    @Mock
    private OutboxEventClaimService claimService;

    @Mock
    private OutboxEventRepository repository;

    @Mock
    private OutboxEventPublicationService publicationService;

    @Mock
    private RabbitTemplate rabbitTemplate;

    @InjectMocks
    private OutboxEventRelay relay;

    private UUID eventId;
    private String workerId;
    private OutboxEvent event;

    @BeforeEach
    void setUp() {
        eventId = UUID.randomUUID();
        workerId = "test-worker";
        event = new OutboxEvent(
                eventId,
                UUID.randomUUID(),
                "travel.deleted",
                "{\"eventId\":\"" + eventId + "\"}",
                "00-traceid-spanid-01");
    }

    private void givenClaimedEvent() {
        when(claimService.claimPendingEvents()).thenReturn(List.of(eventId));
        when(claimService.getWorkerId()).thenReturn(workerId);
        when(repository.findClaimedEvents(eq(workerId), any()))
                .thenReturn(List.of(event));
    }

    @Test
    void publishesEventAndMarksItPublishedAfterAck() throws Exception {
        givenClaimedEvent();
        when(publicationService.markPublished(eventId, workerId))
                .thenReturn(true);

        ArgumentCaptor<CorrelationData> correlationCaptor =
                ArgumentCaptor.forClass(CorrelationData.class);
        ArgumentCaptor<MessagePostProcessor> processorCaptor =
                ArgumentCaptor.forClass(MessagePostProcessor.class);

        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(
                    new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                eq("travel.events"),
                eq("travel.deleted"),
                eq(event.getPayload()),
                any(MessagePostProcessor.class),
                any(CorrelationData.class));

        relay.relayPendingEvents();

        verify(rabbitTemplate).convertAndSend(
                eq("travel.events"),
                eq("travel.deleted"),
                eq(event.getPayload()),
                processorCaptor.capture(),
                correlationCaptor.capture());

        verify(publicationService).markPublished(eventId, workerId);

        Message message = processorCaptor.getValue().postProcessMessage(
                new Message(new byte[0]));

        assertThat(message.getMessageProperties().getHeaders())
                .containsEntry("traceparent", event.getTraceparent());
        assertThat(correlationCaptor.getValue().getId())
                .isEqualTo(eventId.toString());
    }

    @Test
    void doesNotMarkEventPublishedAfterNack() {
        givenClaimedEvent();

        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(
                    new CorrelationData.Confirm(false, "broker rejected"));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                eq("travel.events"),
                eq("travel.deleted"),
                eq(event.getPayload()),
                any(MessagePostProcessor.class),
                any(CorrelationData.class));

        relay.relayPendingEvents();

        verify(publicationService, never())
                .markPublished(eventId, workerId);
    }

    @Test
    void doesNotMarkEventPublishedWhenMessageIsReturned() {
        givenClaimedEvent();

        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.setReturned(new ReturnedMessage(
                    new Message(new byte[0]),
                    312,
                    "NO_ROUTE",
                    "travel.events",
                    "travel.deleted"));
            correlation.getFuture().complete(
                    new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                eq("travel.events"),
                eq("travel.deleted"),
                eq(event.getPayload()),
                any(MessagePostProcessor.class),
                any(CorrelationData.class));

        relay.relayPendingEvents();

        verify(publicationService, never())
                .markPublished(eventId, workerId);
    }
}
