package com.travelplan.booking.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.travelplan.booking.booking.TravelCopy;
import com.travelplan.booking.booking.TravelCopyWriter;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the reader does with a valid, a repeated and a broken message. The real
 * SQL (version rule, deleted wins) is in TravelSavedDatabaseTest.
 */
class TravelSavedListenerTest {

    private static final UUID EVENT = UUID.randomUUID();
    private static final UUID TRAVEL = UUID.randomUUID();
    private static final UUID MANAGER = UUID.randomUUID();
    private static final String TRACEPARENT = "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ProcessedEventRepository processedEvents = mock(ProcessedEventRepository.class);
    private final TravelCopyWriter copies = mock(TravelCopyWriter.class);
    private final Tracer tracer = mock(Tracer.class);
    private final Propagator propagator = mock(Propagator.class);
    private final Span.Builder independentBuilder = mock(Span.Builder.class);
    private final Span independentSpan = mock(Span.class);
    private final Tracer.SpanInScope independentScope = mock(Tracer.SpanInScope.class);
    private final TraceContextHandler traceContext = new TraceContextHandler(tracer, propagator);
    private final TravelSavedListener listener = new TravelSavedListener(JSON, processedEvents, copies, traceContext);

    @BeforeEach
    void independentSpanMock() {
        given(tracer.spanBuilder()).willReturn(independentBuilder);
        given(independentBuilder.setNoParent()).willReturn(independentBuilder);
        given(independentBuilder.name("rabbitmq.consume")).willReturn(independentBuilder);
        given(independentBuilder.kind(Span.Kind.CONSUMER)).willReturn(independentBuilder);
        given(independentBuilder.start()).willReturn(independentSpan);
        given(tracer.withSpan(independentSpan)).willReturn(independentScope);
    }

    /**
     * The full event as travel sends it: the fields the copy does not need are
     * ignored.
     */
    @Test
    void validMessageSavesTheCopyFromTheFieldsItNeeds() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(copies.save(any())).willReturn(1);

        listener.onTravelSaved(message(fullEvent()));

        InOrder order = inOrder(processedEvents, copies);
        order.verify(processedEvents).insertIfNew(EVENT);
        order.verify(copies).save(new TravelCopy(TRAVEL, 3, "Desert week", LocalDate.of(2027, 1, 10),
                LocalDate.of(2027, 1, 16), new BigDecimal("499.00"), 12, MANAGER));
    }

    /** 0 is a real value for the price and the version, never a missing one. */
    @Test
    void zeroPriceAndZeroVersionAreValid() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        Map<String, Object> event = event();
        event.put("price", 0);
        event.put("version", 0);

        listener.onTravelSaved(message(JSON.writeValueAsString(event)));

        ArgumentCaptor<TravelCopy> saved = ArgumentCaptor.forClass(TravelCopy.class);
        verify(copies).save(saved.capture());
        assertThat(saved.getValue().version()).isZero();
        assertThat(saved.getValue().price()).isEqualByComparingTo("0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"eventId", "travelId", "version", "title", "startDate", "endDate", "price", "capacity",
            "managerId"})
    void missingFieldIsABrokenMessage(String field) {
        Map<String, Object> event = event();
        event.remove(field);
        Message broken = message(JSON.writeValueAsString(event));

        assertThatThrownBy(() -> listener.onTravelSaved(broken)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("travel.saved without " + field);
        verifyNoInteractions(processedEvents, copies);
    }

    @ParameterizedTest
    @ValueSource(strings = {"version", "capacity", "price"})
    void nullNumberIsABrokenMessage(String field) {
        Map<String, Object> event = event();
        event.put(field, null);
        Message broken = message(JSON.writeValueAsString(event));

        assertThatThrownBy(() -> listener.onTravelSaved(broken)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("travel.saved without " + field);
        verifyNoInteractions(processedEvents, copies);
    }

    @Test
    void brokenJsonIsRejected() {
        Message broken = message("{not json");

        assertThatThrownBy(() -> listener.onTravelSaved(broken)).isInstanceOf(JacksonException.class);
        verify(processedEvents, never()).insertIfNew(any());
    }

    @Test
    void sameEventAgainDoesNothing() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(0);

        listener.onTravelSaved(message(fullEvent()));

        verifyNoInteractions(copies);
    }

    /**
     * Older version or deleted travel: the writer keeps the copy, and that is not
     * an error.
     */
    @Test
    void copyKeptIsNotAnError() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(copies.save(any())).willReturn(0);

        listener.onTravelSaved(message(fullEvent()));

        verify(copies).save(any());
    }

    @Test
    void traceparentHeaderIsExtracted() {
        Span continued = mock(Span.class);
        Tracer.SpanInScope continuedScope = mock(Tracer.SpanInScope.class);
        Span.Builder extracted = mock(Span.Builder.class);
        given(propagator.extract(any(), any())).willReturn(extracted);
        given(extracted.name("rabbitmq.consume")).willReturn(extracted);
        given(extracted.kind(Span.Kind.CONSUMER)).willReturn(extracted);
        given(extracted.start()).willReturn(continued);
        given(tracer.withSpan(continued)).willReturn(continuedScope);
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        Message message = message(fullEvent());
        message.getMessageProperties().setHeader("traceparent", TRACEPARENT);

        listener.onTravelSaved(message);

        ArgumentCaptor<Object> carrier = ArgumentCaptor.forClass(Object.class);
        verify(propagator).extract(carrier.capture(), any());
        assertThat(carrier.getValue()).isEqualTo(Map.of("traceparent", TRACEPARENT));
        verify(tracer).withSpan(continued);
        verify(continuedScope).close();
        verify(continued).end();
        verify(independentBuilder, never()).start();
        verify(copies).save(any());
    }

    @Test
    void failingMessageMarksTheConsumerSpanAsFailedAndStillFails() {
        Map<String, Object> event = event();
        event.remove("title");
        Message broken = message(JSON.writeValueAsString(event));

        assertThatThrownBy(() -> listener.onTravelSaved(broken)).isInstanceOf(IllegalArgumentException.class);

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(independentSpan).error(error.capture());
        assertThat(error.getValue()).isInstanceOf(IllegalArgumentException.class);
        verify(independentScope).close();
        verify(independentSpan).end();
    }

    /** The nine fields the copy needs, as travel's outbox writes them. */
    private static Map<String, Object> event() {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventId", EVENT.toString());
        event.put("travelId", TRAVEL.toString());
        event.put("version", 3);
        event.put("title", "Desert week");
        event.put("startDate", "2027-01-10");
        event.put("endDate", "2027-01-16");
        event.put("price", new BigDecimal("499.00"));
        event.put("capacity", 12);
        event.put("managerId", MANAGER.toString());
        return event;
    }

    /** The whole contract body, with the fields the reader ignores. */
    private static String fullEvent() {
        Map<String, Object> event = event();
        event.put("occurredAt", "2026-12-23T09:00:00Z");
        event.put("description", null);
        event.put("durationDays", 7);
        event.put("destinations", java.util.List.of(Map.of("name", "Merzouga")));
        event.put("activities", java.util.List.of());
        event.put("accommodations", java.util.List.of());
        event.put("transports", java.util.List.of());
        event.put("somethingNew", "ignored");
        return JSON.writeValueAsString(event);
    }

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }
}
