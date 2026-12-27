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

import com.travelplan.booking.booking.BookingRepository;
import com.travelplan.booking.booking.TravelCopyWriter;
import com.travelplan.booking.booking.TravelSeats;
import com.travelplan.booking.booking.TravelSeatsRepository;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the consumer does with a new, a repeated and a broken message. The lock
 * and the real SQL are in DeletedEventsDatabaseTest.
 */
class TravelDeletedListenerTest {

    private static final UUID EVENT = UUID.randomUUID();
    private static final UUID TRAVEL = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
    private static final String TRACEPARENT = "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01";

    private final ProcessedEventRepository processedEvents = mock(ProcessedEventRepository.class);
    private final TravelSeatsRepository seats = mock(TravelSeatsRepository.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final TravelCopyWriter copies = mock(TravelCopyWriter.class);
    private final Tracer tracer = mock(Tracer.class);
    private final Propagator propagator = mock(Propagator.class);
    private final Span.Builder independentBuilder = mock(Span.Builder.class);
    private final Span independentSpan = mock(Span.class);
    private final Tracer.SpanInScope independentScope = mock(Tracer.SpanInScope.class);
    private final TraceContextHandler traceContext = new TraceContextHandler(tracer, propagator);
    private final TravelDeletedListener listener = new TravelDeletedListener(JsonMapper.builder().build(),
            processedEvents, seats, bookings, copies, traceContext, Clock.fixed(NOW, ZoneOffset.UTC));

    @org.junit.jupiter.api.BeforeEach
    void independentSpanMock() {
        given(tracer.spanBuilder()).willReturn(independentBuilder);
        given(independentBuilder.setNoParent()).willReturn(independentBuilder);
        given(independentBuilder.name("rabbitmq.consume")).willReturn(independentBuilder);
        given(independentBuilder.kind(Span.Kind.CONSUMER)).willReturn(independentBuilder);
        given(independentBuilder.start()).willReturn(independentSpan);
        given(tracer.withSpan(independentSpan)).willReturn(independentScope);
    }

    /**
     * Create and lock the seats row, cancel the active bookings, free every place,
     * mark the copy deleted. Nothing is deleted.
     */
    @Test
    void newEventLocksTheRowCancelsTheBookingsFreesThePlacesAndMarksTheCopy() {
        TravelSeats row = seatsWithBooked(3);
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.cancelActiveOfTravelNow(TRAVEL, NOW)).willReturn(3);

        listener.onTravelDeleted(message("""
                {"eventId":"%s","travelId":"%s","occurredAt":"2026-12-14T19:00:00Z"}""".formatted(EVENT, TRAVEL)));

        InOrder order = inOrder(processedEvents, seats, bookings, copies);
        order.verify(processedEvents).insertIfNew(EVENT);
        order.verify(seats).insertIfMissing(TRAVEL);
        order.verify(seats).findByIdForUpdate(TRAVEL);
        order.verify(bookings).cancelActiveOfTravelNow(TRAVEL, NOW);
        order.verify(copies).markDeleted(TRAVEL, NOW);
        assertThat(row.getBooked()).isZero();
        verify(bookings, never()).deleteAll();
        verify(seats, never()).delete(any());
    }

    /**
     * No booking ever: the row is still created and locked, the copy still marked.
     */
    @Test
    void travelWithoutBookingsIsStillLockedAndMarked() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(new TravelSeats(TRAVEL)));

        listener.onTravelDeleted(message(body()));

        verify(seats).insertIfMissing(TRAVEL);
        verify(copies).markDeleted(TRAVEL, NOW);
    }

    @Test
    void sameEventAgainDoesNothing() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(0);

        listener.onTravelDeleted(message(body()));

        verifyNoInteractions(seats, bookings, copies);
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
    void missingEventIdIsRejected() {
        Message noEvent = message("""
                {"travelId":"%s"}""".formatted(TRAVEL));

        assertThatThrownBy(() -> listener.onTravelDeleted(noEvent)).isInstanceOf(IllegalArgumentException.class);
        verify(processedEvents, never()).insertIfNew(any());
    }

    /**
     * The span from extract() is the one used. That its parent is the header's span
     * is checked with the real tracer in TraceContextHandlerOtelTest.
     */
    @Test
    void traceparentHeaderIsExtractedForTravelDeleted() {
        Span continued = mock(Span.class);
        Tracer.SpanInScope continuedScope = mock(Tracer.SpanInScope.class);
        givenExtractStarts(continued, continuedScope);
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(new TravelSeats(TRAVEL)));
        Message message = message(body());
        message.getMessageProperties().setHeader("traceparent", TRACEPARENT);

        listener.onTravelDeleted(message);

        ArgumentCaptor<Object> carrier = ArgumentCaptor.forClass(Object.class);
        verify(propagator).extract(carrier.capture(), any());
        assertThat(carrier.getValue()).isEqualTo(Map.of("traceparent", TRACEPARENT));
        verify(tracer).withSpan(continued);
        verify(continuedScope).close();
        verify(continued).end();
        verify(independentBuilder, never()).start();
        verify(copies).markDeleted(TRAVEL, NOW);
    }

    @Test
    void failingMessageMarksTheConsumerSpanAsFailedAndStillFails() {
        Message noTravel = message("""
                {"eventId":"%s"}""".formatted(EVENT));

        assertThatThrownBy(() -> listener.onTravelDeleted(noTravel)).isInstanceOf(IllegalArgumentException.class);

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(independentSpan).error(error.capture());
        assertThat(error.getValue()).isInstanceOf(IllegalArgumentException.class);
        verify(independentScope).close();
        verify(independentSpan).end();
    }

    private void givenExtractStarts(Span continued, Tracer.SpanInScope continuedScope) {
        Span.Builder extracted = mock(Span.Builder.class);
        given(propagator.extract(any(), any())).willReturn(extracted);
        given(extracted.name("rabbitmq.consume")).willReturn(extracted);
        given(extracted.kind(Span.Kind.CONSUMER)).willReturn(extracted);
        given(extracted.start()).willReturn(continued);
        given(tracer.withSpan(continued)).willReturn(continuedScope);
    }

    private static String body() {
        return """
                {"eventId":"%s","travelId":"%s"}""".formatted(EVENT, TRAVEL);
    }

    private static TravelSeats seatsWithBooked(int booked) {
        TravelSeats row = new TravelSeats(TRAVEL);
        for (int i = 0; i < booked; i++) {
            row.tryBook(Integer.MAX_VALUE);
        }
        return row;
    }

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }
}
