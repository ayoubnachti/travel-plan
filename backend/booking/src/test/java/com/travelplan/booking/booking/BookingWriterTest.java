package com.travelplan.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.messaging.outbox.BookingOutboxService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/**
 * The rules applied under the row lock. The lock itself needs a real
 * PostgreSQL: see BookingConcurrencyTest and SubscriptionDatabaseTest.
 */
class BookingWriterTest {

    private static final UUID TRAVEL = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID MANAGER = UUID.randomUUID();
    private static final LocalDate START = LocalDate.of(2027, 1, 10);

    private final TravelSeatsRepository seats = mock(TravelSeatsRepository.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final TravelCopyWriter copies = mock(TravelCopyWriter.class);
    private final BookingOutboxService outbox = mock(BookingOutboxService.class);
    private final BookingWriter writer = new BookingWriter(seats, bookings, copies, outbox);
    private final TravelSeats row = new TravelSeats(TRAVEL);

    @Test
    void addTakesOnePlaceUnderTheLockConfirmedWithNothingPaidThenSavesTheCopy() {
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.save(any(Booking.class))).willAnswer(call -> call.getArgument(0));

        Booking booking = writer.add(travel(2, null), USER);

        assertThat(booking.getUserId()).isEqualTo(USER);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(booking.getAmountPaid()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(row.getBooked()).isEqualTo(1);
        InOrder order = inOrder(seats, bookings, copies);
        order.verify(seats).insertIfMissing(TRAVEL);
        order.verify(seats).findByIdForUpdate(TRAVEL);
        order.verify(bookings).save(any(Booking.class));
        // Missing price (before L4): saved as 0.
        order.verify(copies)
                .save(new TravelCopy(TRAVEL, 7, "Desert week", START, START.plusDays(6), BigDecimal.ZERO, 2, MANAGER));
        verify(outbox).confirmed(booking);
    }

    @Test
    void addKeepsTheTravelsPriceInTheCopyButTheBookingStaysFree() {
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.save(any(Booking.class))).willAnswer(call -> call.getArgument(0));

        Booking booking = writer.add(travel(2, new BigDecimal("499.00")), USER);

        assertThat(booking.getAmountPaid()).isEqualByComparingTo(BigDecimal.ZERO);
        verify(copies).save(new TravelCopy(TRAVEL, 7, "Desert week", START, START.plusDays(6), new BigDecimal("499.00"),
                2, MANAGER));
    }

    @Test
    void fullTravelGives409AndSavesNothing() {
        row.tryBook(1);
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));

        TravelInfo travel = travel(1, null);

        assertThatThrownBy(() -> writer.add(travel, USER)).isInstanceOf(BookingConflictException.class)
                .hasMessage("This travel is full (capacity 1).");
        verify(bookings, never()).save(any());
        verify(copies, never()).save(any());
    }

    @Test
    void alreadySubscribedGives409() {
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.existsActive(TRAVEL, USER)).willReturn(true);

        TravelInfo travel = travel(5, null);

        assertThatThrownBy(() -> writer.add(travel, USER)).isInstanceOf(BookingConflictException.class)
                .hasMessage("This traveler is already subscribed to this travel.");
        assertThat(row.getBooked()).isZero();
    }

    /**
     * travel.deleted already handled: 404 as for an unknown travel, nothing saved.
     */
    @Test
    void deletedTravelGives404UnderTheLockAndSavesNothing() {
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(copies.isDeleted(TRAVEL)).willReturn(true);

        TravelInfo travel = travel(5, null);

        assertThatThrownBy(() -> writer.add(travel, USER)).isInstanceOf(RemoteNotFoundException.class)
                .hasMessage("No travel with id " + TRAVEL + ".");
        InOrder order = inOrder(seats, copies);
        order.verify(seats).findByIdForUpdate(TRAVEL);
        order.verify(copies).isDeleted(TRAVEL);
        assertThat(row.getBooked()).isZero();
        verify(bookings, never()).save(any());
        verify(copies, never()).save(any());
    }

    @Test
    void cancelGivesThePlaceBackWhenItCancelledTheBooking() {
        UUID id = UUID.randomUUID();
        row.tryBook(5);
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.cancelNow(eq(id), any())).willReturn(1);
        Booking current = mock(Booking.class);
        given(current.getStatus()).willReturn(BookingStatus.CONFIRMED);
        given(current.getUserId()).willReturn(USER);
        given(bookings.findById(id)).willReturn(Optional.of(current));

        writer.cancel(id, TRAVEL);

        assertThat(row.getBooked()).isZero();
        verify(outbox).cancelled(current);
    }

    @Test
    void cancelOfABookingNoLongerActiveKeepsTheCount() {
        UUID id = UUID.randomUUID();
        row.tryBook(5);
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.cancelNow(eq(id), any())).willReturn(0);

        writer.cancel(id, TRAVEL);

        assertThat(row.getBooked()).isEqualTo(1);
        verify(outbox, never()).cancelled(any());
    }

    @Test
    void cancellingPendingBookingDoesNotPublishCancellationEvent() {
        UUID id = UUID.randomUUID();
        row.tryBook(5);
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.cancelNow(eq(id), any())).willReturn(1);
        Booking current = mock(Booking.class);
        given(current.getStatus()).willReturn(BookingStatus.PENDING);
        given(bookings.findById(id)).willReturn(Optional.of(current));

        writer.cancel(id, TRAVEL);

        verify(outbox, never()).cancelled(any());
    }

    @Test
    void cancelWithoutSeatsRowChangesNothing() {
        UUID id = UUID.randomUUID();
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.empty());

        writer.cancel(id, TRAVEL);

        verify(bookings, never()).cancelNow(any(), any());
    }

    @Test
    void confirmingPendingBookingPublishesOneConfirmedEvent() {
        UUID id = UUID.randomUUID();
        Booking confirmed = mock(Booking.class);

        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.confirmPendingNow(id, new BigDecimal("499.00"), PaidWith.CARD)).willReturn(1);
        given(bookings.findById(id)).willReturn(Optional.of(confirmed));

        boolean result = writer.confirmPending(id, TRAVEL, new BigDecimal("499.00"), PaidWith.CARD);

        assertThat(result).isTrue();
        verify(outbox).confirmed(confirmed);
    }

    @Test
    void confirmingBookingThatIsNoLongerPendingPublishesNothing() {
        UUID id = UUID.randomUUID();

        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.confirmPendingNow(id, new BigDecimal("499.00"), PaidWith.CARD)).willReturn(0);

        boolean result = writer.confirmPending(id, TRAVEL, new BigDecimal("499.00"), PaidWith.CARD);

        assertThat(result).isFalse();
        verify(bookings, never()).findById(id);
        verify(outbox, never()).confirmed(any());
    }

    @Test
    void deletingPendingBookingReleasesPlaceWithoutPublishingEvent() {
        UUID id = UUID.randomUUID();
        row.tryBook(5);

        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.deletePendingNow(id)).willReturn(1);

        boolean result = writer.deletePending(id, TRAVEL);

        assertThat(result).isTrue();
        assertThat(row.getBooked()).isZero();
        verify(outbox, never()).confirmed(any());
        verify(outbox, never()).cancelled(any());
    }

    private static TravelInfo travel(int capacity, BigDecimal price) {
        return new TravelInfo(TRAVEL, "Desert week", START, START.plusDays(6), capacity, MANAGER, 7, price);
    }
}
