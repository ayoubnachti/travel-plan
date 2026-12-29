package com.travelplan.booking.booking;

import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.messaging.outbox.BookingOutboxService;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database part of adding and cancelling a booking, one transaction each.
 * Separate from {@link BookingService} so the HTTP calls to travel and user
 * happen before the transaction: the row lock is held only for a few SQL
 * statements.
 */
@Component
class BookingWriter {

    private final TravelSeatsRepository seats;
    private final BookingRepository bookings;
    private final TravelCopyWriter copies;
    private final BookingOutboxService outbox;

    BookingWriter(TravelSeatsRepository seats, BookingRepository bookings, TravelCopyWriter copies,
            BookingOutboxService outbox) {
        this.seats = seats;
        this.bookings = bookings;
        this.copies = copies;
        this.outbox = outbox;
    }

    /**
     * Takes a place on the travel for this user: a {@code CONFIRMED} booking with 0
     * paid (payment is L7). Saves the travel's copy in the same transaction.
     * <p>
     * A travel deleted since the HTTP check ({@code travel.deleted} already
     * handled): 404 as for an unknown travel, and the whole transaction rolls back,
     * the seats row just created included.
     */
    @Transactional
    Booking add(TravelInfo travel, UUID userId) {
        UUID travelId = travel.id();
        seats.insertIfMissing(travelId);
        TravelSeats row = seats.findByIdForUpdate(travelId).orElseThrow();
        // travel.deleted takes the same lock: it has either fully run or not started.
        if (copies.isDeleted(travelId)) {
            throw new RemoteNotFoundException("travel", travelId.toString());
        }
        // Checked under the lock: every booking of this travel goes through the same
        // row. Only active bookings count: a cancelled traveler can subscribe again.
        if (bookings.existsActive(travelId, userId)) {
            throw new BookingConflictException("This traveler is already subscribed to this travel.");
        }
        if (!row.tryBook(travel.capacity())) {
            throw new BookingConflictException("This travel is full (capacity " + travel.capacity() + ").");
        }
        Booking booking = bookings.save(new Booking(travelId, userId));
        copies.save(new TravelCopy(travelId, travel.version(), travel.title(), travel.startDate(), travel.endDate(),
                travel.priceOrZero(), travel.capacity(), travel.managerId()));
        outbox.confirmed(booking);
        return booking;
    }

    /**
     * Cancels the booking if it is still active, and gives its place back only
     * then: two cancels at once free one place, and neither fails. The seats row
     * always exists for a booking (foreign key) and is never deleted; the empty
     * case is only a guard.
     */
    @Transactional
    void cancel(UUID bookingId, UUID travelId) {
        Optional<TravelSeats> row = seats.findByIdForUpdate(travelId);
        if (row.isEmpty()) {
            return;
        }
        Booking current = bookings.findById(bookingId).orElse(null);
        if (bookings.cancelNow(bookingId, Instant.now()) == 1) {
            row.get().release();
            if (current != null && current.getStatus() == BookingStatus.CONFIRMED && current.getUserId() != null) {
                outbox.cancelled(current);
            }
        }
    }
}
