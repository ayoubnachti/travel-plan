package com.travelplan.booking.event;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.travelplan.booking.booking.BookingRepository;
import com.travelplan.booking.booking.TravelSeatsRepository;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** What the consumer does with a new, a repeated and a broken message. */
class TravelDeletedListenerTest {

    private static final UUID EVENT = UUID.randomUUID();
    private static final UUID TRAVEL = UUID.randomUUID();

    private final ProcessedEventRepository processedEvents = mock(ProcessedEventRepository.class);
    private final TravelSeatsRepository seats = mock(TravelSeatsRepository.class);
    private final Tracer tracer = mock(Tracer.class);
    private final Propagator propagator = mock(Propagator.class);
    private final Span.Builder independentBuilder = mock(Span.Builder.class);
    private final Span independentSpan = mock(Span.class);
    private final TraceContextHandler traceContext = new TraceContextHandler(tracer, propagator);
    private final TravelDeletedListener listener = new TravelDeletedListener(JsonMapper.builder().build(),
            processedEvents, seats, mock(BookingRepository.class), traceContext);

    @org.junit.jupiter.api.BeforeEach
    void independentSpanMock() {
        given(tracer.spanBuilder()).willReturn(independentBuilder);
        given(independentBuilder.setNoParent()).willReturn(independentBuilder);
        given(independentBuilder.name("rabbitmq.consume")).willReturn(independentBuilder);
        given(independentBuilder.kind(Span.Kind.CONSUMER)).willReturn(independentBuilder);
        given(independentBuilder.start()).willReturn(independentSpan);
        given(tracer.withSpan(independentSpan)).willReturn(mock(Tracer.SpanInScope.class));
    }

    @Test
    void newEventDeletesTheTravelsBookings() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);

        listener.onTravelDeleted(message("""
                {"eventId":"%s","travelId":"%s","occurredAt":"2026-12-14T19:00:00Z"}""".formatted(EVENT, TRAVEL)));

        verify(seats).deleteNow(TRAVEL);
    }

    @Test
    void sameEventAgainDoesNothing() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(0);

        listener.onTravelDeleted(message("""
                {"eventId":"%s","travelId":"%s"}""".formatted(EVENT, TRAVEL)));

        verify(seats, never()).deleteNow(any());
    }

    @Test
    void brokenJsonIsRejected() {
        Message broken = message("{not json");

        assertThatThrownBy(() -> listener.onTravelDeleted(broken)).isInstanceOf(JacksonException.class);
        verify(processedEvents, never()).insertIfNew(any());
    }

    @Test
    void missingTravelIdIsRejected() {
        Message noTravel = message("""
                {"eventId":"%s"}""".formatted(EVENT));

        assertThatThrownBy(() -> listener.onTravelDeleted(noTravel)).isInstanceOf(IllegalArgumentException.class);
        verify(processedEvents, never()).insertIfNew(any());
    }

    @Test
    void traceparentHeaderIsExtractedForTravelDeleted() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        Message message = message("""
                {"eventId":"%s","travelId":"%s"}""".formatted(EVENT, TRAVEL));
        message.getMessageProperties().setHeader("traceparent",
                "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01");

        listener.onTravelDeleted(message);

        verify(propagator).extract(any(), any());
        verify(seats).deleteNow(TRAVEL);
    }

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }
}
