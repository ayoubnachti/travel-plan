package com.travelplan.booking.booking;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.messaging.outbox.BookingOutboxService;

/**
 * The database part of adding, confirming and cancelling a booking, one
 * transaction each, all under the travel's seats row lock (ADR-007). Separate
 * from {@link BookingService} and {@link BookingPayments} so the HTTP calls to
 * travel, user and payment happen outside any transaction: the row lock is held
 * only for a few SQL statements.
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
     * paid (a free travel, or an ADMIN adding a traveler). A paid subscription uses
     * {@link #addPending}. Saves the travel's copy in the same transaction.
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
        saveCopy(travel);
        outbox.confirmed(booking);
        return booking;
    }

    /** What {@link #addPending} did. */
    record Pending(Booking booking, boolean created) {
    }

    /**
     * L7: takes a place for a paid subscription, a {@code PENDING} booking with the
     * payment id and the price to capture. Same checks as {@link #add}, after one
     * more: a booking that already has this payment id is returned as it is
     * ({@code created} false). Two identical requests can arrive together; the
     * second waits for the lock, then finishes the first one's booking instead of
     * getting "already subscribed".
     */
    @Transactional
    Pending addPending(TravelInfo travel, UUID userId, UUID paymentId, BigDecimal amountDue) {
        UUID travelId = travel.id();
        seats.insertIfMissing(travelId);
        TravelSeats row = seats.findByIdForUpdate(travelId).orElseThrow();
        Optional<Booking> existing = bookings.findByPaymentId(paymentId);
        if (existing.isPresent()) {
            return new Pending(existing.get(), false);
        }
        if (copies.isDeleted(travelId)) {
            throw new RemoteNotFoundException("travel", travelId.toString());
        }
        if (bookings.existsActive(travelId, userId)) {
            throw new BookingConflictException("This traveler is already subscribed to this travel.");
        }
        if (!row.tryBook(travel.capacity())) {
            throw new BookingConflictException("This travel is full (capacity " + travel.capacity() + ").");
        }
        Booking booking = bookings.save(Booking.pending(travelId, userId, paymentId, amountDue));
        saveCopy(travel);
        return new Pending(booking, true);
    }

    /**
     * L7: the capture is done. Confirms the booking with what was paid, only if it
     * is still {@code PENDING}. The place was taken when it became {@code PENDING}:
     * nothing changes in {@code travel_seats}.
     *
     * @return true if this call confirmed it
     */
    @Transactional
    boolean confirmPending(UUID bookingId, UUID travelId, BigDecimal amountPaid, PaidWith paidWith) {
        seats.findByIdForUpdate(travelId);
        if (bookings.confirmPendingNow(bookingId, amountPaid, paidWith) != 1) {
            return false;
        }
        Booking confirmed = bookings.findById(bookingId)
                .orElseThrow(() -> new IllegalStateException("Confirmed booking disappeared: " + bookingId));
        outbox.confirmed(confirmed);
        return true;
    }

    /**
     * L7: the payment was refused or is not possible. Deletes the booking if it is
     * still {@code PENDING}, and gives its place back only then.
     *
     * @return true if this call deleted it
     */
    @Transactional
    boolean deletePending(UUID bookingId, UUID travelId) {
        Optional<TravelSeats> row = seats.findByIdForUpdate(travelId);
        if (row.isEmpty()) {
            return false;
        }
        if (bookings.deletePendingNow(bookingId) == 1) {
            row.get().release();
            return true;
        }
        return false;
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

    /**
     * {@code priceOrZero()}: only the ADMIN's add can get here without a price; a
     * subscription needs one (503 before this).
     */
    private void saveCopy(TravelInfo travel) {
        copies.save(new TravelCopy(travel.id(), travel.version(), travel.title(), travel.startDate(), travel.endDate(),
                travel.priceOrZero(), travel.capacity(), travel.managerId()));
    }
}
