package com.travelplan.travel.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelplan.travel.domain.Travel;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class OutboxEventServiceTest {

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Mock
    private OutboxEventRepository repository;

    @Mock
    private Tracer tracer;

    @Mock
    private Propagator propagator;

    private final JsonMapper json = JsonMapper.builder().build();

    private OutboxEventService service;

    private final UUID travelId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new OutboxEventService(repository, json, tracer, propagator);
    }

    private Travel travel() {
        Travel travel = mock(Travel.class);
        when(travel.getId()).thenReturn(travelId);
        return travel;
    }

    private OutboxEvent savedEvent() {
        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void bodyIsExactlyTheAgreedContract() {
        service.recordTravelDeleted(travel());

        OutboxEvent event = savedEvent();
        JsonNode body = json.readTree(event.getPayload());

        assertThat(event.getEventType()).isEqualTo("travel.deleted");
        assertThat(event.getAggregateId()).isEqualTo(travelId);
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("eventId", "travelId", "occurredAt");
        assertThat(body.get("eventId").asString()).isEqualTo(event.getId().toString());
        assertThat(body.get("travelId").asString()).isEqualTo(travelId.toString());
        // ISO-8601 text, not a number
        assertThat(body.get("occurredAt").isString()).isTrue();
    }

    @Test
    void storesTheW3cTraceparentOfTheCurrentSpan() {
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        doAnswer(invocation -> {
            Map<String, String> carrier = invocation.getArgument(1);
            Propagator.Setter<Map<String, String>> setter = invocation.getArgument(2);
            setter.set(carrier, "traceparent", TRACEPARENT);
            return null;
        }).when(propagator).inject(eq(context), any(), any());

        service.recordTravelDeleted(travel());

        assertThat(savedEvent().getTraceparent()).isEqualTo(TRACEPARENT);
    }

    @Test
    void storesNoTraceparentOutsideARequest() {
        when(tracer.currentSpan()).thenReturn(null);

        service.recordTravelDeleted(travel());

        assertThat(savedEvent().getTraceparent()).isNull();
    }
}
