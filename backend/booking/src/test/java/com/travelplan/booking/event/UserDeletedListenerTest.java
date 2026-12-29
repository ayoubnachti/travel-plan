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
import com.travelplan.booking.feedback.FeedbackDataRetentionService;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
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
 * What the consumer does with a new, a repeated and a broken message. Today is
 * 2026-12-22 (UTC). The lock and the real SQL are in DeletedEventsDatabaseTest.
 */
class UserDeletedListenerTest {

    private static final UUID EVENT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID TRAVEL_A = UUID.randomUUID();
    private static final UUID TRAVEL_B = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-22T23:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);
    private static final String TRACEPARENT = "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01";

    private final ProcessedEventRepository processedEvents = mock(ProcessedEventRepository.class);
    private final TravelSeatsRepository seats = mock(TravelSeatsRepository.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final TravelCopyWriter copies = mock(TravelCopyWriter.class);
    private final FeedbackDataRetentionService feedbackDataRetention = mock(FeedbackDataRetentionService.class);
    private final Tracer tracer = mock(Tracer.class);
    private final Propagator propagator = mock(Propagator.class);
    private final Span.Builder independentBuilder = mock(Span.Builder.class);
    private final Span independentSpan = mock(Span.class);
    private final TraceContextHandler traceContext = new TraceContextHandler(tracer, propagator);
    private final UserDeletedListener listener = new UserDeletedListener(JsonMapper.builder().build(), processedEvents,
            seats, bookings, copies, traceContext, Clock.fixed(NOW, ZoneOffset.UTC), feedbackDataRetention);

    @org.junit.jupiter.api.BeforeEach
    void independentSpanMock() {
        given(tracer.spanBuilder()).willReturn(independentBuilder);
        given(independentBuilder.setNoParent()).willReturn(independentBuilder);
        given(independentBuilder.name("rabbitmq.consume")).willReturn(independentBuilder);
        given(independentBuilder.kind(Span.Kind.CONSUMER)).willReturn(independentBuilder);
        given(independentBuilder.start()).willReturn(independentSpan);
        given(tracer.withSpan(independentSpan)).willReturn(mock(Tracer.SpanInScope.class));
    }

    /**
     * Upcoming travels, in travel id order: lock, cancel, give the place back. Then
     * every booking of the user loses its user.
     */
    @Test
    void newEventCancelsEachUpcomingBookingUnderItsLockThenRemovesTheUser() {
        TravelSeats rowA = seatsWithBooked(TRAVEL_A, 3);
        TravelSeats rowB = seatsWithBooked(TRAVEL_B, 1);
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(bookings.findTravelIdsOfUser(USER)).willReturn(List.of(TRAVEL_A, TRAVEL_B));
        given(seats.findByIdForUpdate(TRAVEL_A)).willReturn(Optional.of(rowA));
        given(seats.findByIdForUpdate(TRAVEL_B)).willReturn(Optional.of(rowB));
        given(copies.startDate(TRAVEL_A)).willReturn(Optional.of(TODAY.plusDays(10)));
        given(copies.startDate(TRAVEL_B)).willReturn(Optional.of(TODAY));
        given(bookings.cancelActiveOfUserNow(TRAVEL_A, USER, NOW)).willReturn(1);
        given(bookings.cancelActiveOfUserNow(TRAVEL_B, USER, NOW)).willReturn(1);

        listener.onUserDeleted(message("""
                {"eventId":"%s","userId":"%s","occurredAt":"2026-12-16T13:00:00Z"}""".formatted(EVENT, USER)));

        InOrder order = inOrder(seats, bookings);
        order.verify(seats).findByIdForUpdate(TRAVEL_A);
        order.verify(bookings).cancelActiveOfUserNow(TRAVEL_A, USER, NOW);
        order.verify(seats).findByIdForUpdate(TRAVEL_B);
        order.verify(bookings).cancelActiveOfUserNow(TRAVEL_B, USER, NOW);
        order.verify(bookings).removeUserNow(USER);
        verify(feedbackDataRetention).anonymizeUser(USER);
        assertThat(rowA.getBooked()).isEqualTo(2);
        assertThat(rowB.getBooked()).isZero();
    }

    /** Started yesterday: the booking stays CONFIRMED, only the user goes. */
    @Test
    void travelThatAlreadyStartedKeepsItsBookingAndPlace() {
        TravelSeats rowA = seatsWithBooked(TRAVEL_A, 2);
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(bookings.findTravelIdsOfUser(USER)).willReturn(List.of(TRAVEL_A));
        given(seats.findByIdForUpdate(TRAVEL_A)).willReturn(Optional.of(rowA));
        given(copies.startDate(TRAVEL_A)).willReturn(Optional.of(TODAY.minusDays(1)));

        listener.onUserDeleted(message(body()));

        verify(bookings, never()).cancelActiveOfUserNow(any(), any(), any());
        verify(bookings).removeUserNow(USER);
        assertThat(rowA.getBooked()).isEqualTo(2);
    }

    /** No copy with details: a deleted user must not keep a place. */
    @Test
    void travelWithoutACopyIsCancelled() {
        TravelSeats rowA = seatsWithBooked(TRAVEL_A, 1);
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(bookings.findTravelIdsOfUser(USER)).willReturn(List.of(TRAVEL_A));
        given(seats.findByIdForUpdate(TRAVEL_A)).willReturn(Optional.of(rowA));
        given(copies.startDate(TRAVEL_A)).willReturn(Optional.empty());
        given(bookings.cancelActiveOfUserNow(TRAVEL_A, USER, NOW)).willReturn(1);

        listener.onUserDeleted(message(body()));

        assertThat(rowA.getBooked()).isZero();
    }

    @Test
    void bookingNoLongerActiveGivesNoPlaceBack() {
        TravelSeats rowA = seatsWithBooked(TRAVEL_A, 2);
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(bookings.findTravelIdsOfUser(USER)).willReturn(List.of(TRAVEL_A));
        given(seats.findByIdForUpdate(TRAVEL_A)).willReturn(Optional.of(rowA));
        given(copies.startDate(TRAVEL_A)).willReturn(Optional.of(TODAY.plusDays(5)));
        given(bookings.cancelActiveOfUserNow(TRAVEL_A, USER, NOW)).willReturn(0);

        listener.onUserDeleted(message(body()));

        assertThat(rowA.getBooked()).isEqualTo(2);
        verify(bookings).removeUserNow(USER);
    }

    /** No active booking: still removes the user from the cancelled ones. */
    @Test
    void userWithOnlyCancelledBookingsStillLosesTheirUserId() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(bookings.findTravelIdsOfUser(USER)).willReturn(List.of());

        listener.onUserDeleted(message(body()));

        verifyNoInteractions(seats);
        verify(bookings).removeUserNow(USER);
    }

    @Test
    void sameEventAgainDoesNothing() {
        given(processedEvents.insertIfNew(EVENT)).willReturn(0);

        listener.onUserDeleted(message(body()));

        verifyNoInteractions(seats, bookings, copies);
    }

    @Test
    void brokenJsonIsRejected() {
        Message broken = message("{not json");

        assertThatThrownBy(() -> listener.onUserDeleted(broken)).isInstanceOf(JacksonException.class);
        verify(processedEvents, never()).insertIfNew(any());
    }

    @Test
    void missingUserIdIsRejected() {
        Message noUser = message("""
                {"eventId":"%s"}""".formatted(EVENT));

        assertThatThrownBy(() -> listener.onUserDeleted(noUser)).isInstanceOf(IllegalArgumentException.class);
        verify(processedEvents, never()).insertIfNew(any());
    }

    @Test
    void missingEventIdIsRejected() {
        Message noEvent = message("""
                {"userId":"%s"}""".formatted(USER));

        assertThatThrownBy(() -> listener.onUserDeleted(noEvent)).isInstanceOf(IllegalArgumentException.class);
        verify(processedEvents, never()).insertIfNew(any());
    }

    /**
     * The span from extract() is the one used. That its parent is the header's span
     * is checked with the real tracer in TraceContextHandlerOtelTest.
     */
    @Test
    void traceparentHeaderIsExtractedForUserDeleted() {
        Span.Builder extracted = mock(Span.Builder.class);
        Span continued = mock(Span.class);
        Tracer.SpanInScope continuedScope = mock(Tracer.SpanInScope.class);
        given(propagator.extract(any(), any())).willReturn(extracted);
        given(extracted.name("rabbitmq.consume")).willReturn(extracted);
        given(extracted.kind(Span.Kind.CONSUMER)).willReturn(extracted);
        given(extracted.start()).willReturn(continued);
        given(tracer.withSpan(continued)).willReturn(continuedScope);
        given(processedEvents.insertIfNew(EVENT)).willReturn(1);
        given(bookings.findTravelIdsOfUser(USER)).willReturn(List.of());
        Message message = message(body());
        message.getMessageProperties().setHeader("traceparent", TRACEPARENT);

        listener.onUserDeleted(message);

        ArgumentCaptor<Object> carrier = ArgumentCaptor.forClass(Object.class);
        verify(propagator).extract(carrier.capture(), any());
        assertThat(carrier.getValue()).isEqualTo(Map.of("traceparent", TRACEPARENT));
        verify(tracer).withSpan(continued);
        verify(continuedScope).close();
        verify(continued).end();
        verify(independentBuilder, never()).start();
        verify(bookings).findTravelIdsOfUser(USER);
    }

    private static String body() {
        return """
                {"eventId":"%s","userId":"%s"}""".formatted(EVENT, USER);
    }

    private static TravelSeats seatsWithBooked(UUID travelId, int booked) {
        TravelSeats row = new TravelSeats(travelId);
        for (int i = 0; i < booked; i++) {
            row.tryBook(Integer.MAX_VALUE);
        }
        return row;
    }

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }
}
