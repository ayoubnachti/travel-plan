package com.travelplan.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The rules applied under the row lock. The lock itself needs a real
 * PostgreSQL: see the concurrency test (step 4).
 */
class BookingWriterTest {

    private static final UUID TRAVEL = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    private final TravelSeatsRepository seats = mock(TravelSeatsRepository.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final BookingWriter writer = new BookingWriter(seats, bookings);
    private final TravelSeats row = new TravelSeats(TRAVEL);

    @Test
    void addTakesOnePlaceUnderTheLock() {
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.save(any(Booking.class))).willAnswer(call -> call.getArgument(0));

        Booking booking = writer.add(TRAVEL, USER, 2);

        assertThat(booking.getUserId()).isEqualTo(USER);
        assertThat(row.getBooked()).isEqualTo(1);
        verify(seats).insertIfMissing(TRAVEL);
    }

    @Test
    void fullTravelGives409AndSavesNothing() {
        row.tryBook(1);
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));

        assertThatThrownBy(() -> writer.add(TRAVEL, USER, 1)).isInstanceOf(BookingConflictException.class)
                .hasMessage("This travel is full (capacity 1).");
        verify(bookings, never()).save(any());
    }

    @Test
    void sameTravelerTwiceGives409() {
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.existsByTravelIdAndUserId(TRAVEL, USER)).willReturn(true);

        assertThatThrownBy(() -> writer.add(TRAVEL, USER, 5)).isInstanceOf(BookingConflictException.class)
                .hasMessage("This traveler is already booked on this travel.");
        assertThat(row.getBooked()).isZero();
    }

    @Test
    void removeGivesThePlaceBack() {
        Booking booking = new Booking(TRAVEL, USER);
        row.tryBook(5);
        given(bookings.findById(booking.getId())).willReturn(Optional.of(booking));
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.deleteNow(booking.getId())).willReturn(1);

        writer.remove(booking.getId());

        assertThat(row.getBooked()).isZero();
    }

    @Test
    void removeAlreadyDeletedByAnotherRequestGives404AndKeepsTheCount() {
        Booking booking = new Booking(TRAVEL, USER);
        UUID id = booking.getId();
        row.tryBook(5);
        given(bookings.findById(id)).willReturn(Optional.of(booking));
        given(seats.findByIdForUpdate(TRAVEL)).willReturn(Optional.of(row));
        given(bookings.deleteNow(id)).willReturn(0);

        assertThatThrownBy(() -> writer.remove(id)).isInstanceOf(BookingNotFoundException.class);
        assertThat(row.getBooked()).isEqualTo(1);
    }

    @Test
    void removeUnknownGives404() {
        UUID id = UUID.randomUUID();
        given(bookings.findById(id)).willReturn(Optional.empty());

        assertThatThrownBy(() -> writer.remove(id)).isInstanceOf(BookingNotFoundException.class);
    }
}
