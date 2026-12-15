package com.travelplan.booking.booking;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database part of adding and removing a traveler, one transaction each.
 * Separate from {@link BookingService} so the HTTP calls to travel and user
 * happen before the transaction: the row lock is held only for a few SQL
 * statements.
 */
@Component
class BookingWriter {

    private final TravelSeatsRepository seats;
    private final BookingRepository bookings;

    BookingWriter(TravelSeatsRepository seats, BookingRepository bookings) {
        this.seats = seats;
        this.bookings = bookings;
    }

    @Transactional
    Booking add(UUID travelId, UUID userId, int capacity) {
        seats.insertIfMissing(travelId);
        TravelSeats row = seats.findByIdForUpdate(travelId).orElseThrow();
        // Checked under the lock: every booking of this travel goes through the same
        // row.
        if (bookings.existsByTravelIdAndUserId(travelId, userId)) {
            throw new BookingConflictException("This traveler is already booked on this travel.");
        }
        if (!row.tryBook(capacity)) {
            throw new BookingConflictException("This travel is full (capacity " + capacity + ").");
        }
        return bookings.save(new Booking(travelId, userId));
    }

    @Transactional
    void remove(UUID bookingId) {
        Booking booking = bookings.findById(bookingId).orElseThrow(() -> new BookingNotFoundException(bookingId));
        // No row: the travel was deleted meanwhile, and its bookings with it.
        TravelSeats row = seats.findByIdForUpdate(booking.getTravelId())
                .orElseThrow(() -> new BookingNotFoundException(bookingId));
        // Two removes of the same booking at once: only the one that deletes the row
        // gives the place back.
        if (bookings.deleteNow(bookingId) == 0) {
            throw new BookingNotFoundException(bookingId);
        }
        row.release();
    }
}
