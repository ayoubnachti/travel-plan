package com.travelplan.booking.booking;

import com.travelplan.booking.client.DependencyUnavailableException;
import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.client.TravelApi;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.client.UserApi;
import com.travelplan.booking.client.UserApi.UserInfo;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Subscriptions (docs/contracts.md section 4). Checks the caller, the user and
 * the travel through their services, then lets {@link BookingWriter} change the
 * database under the travel's row lock. The calls to travel and user happen
 * before that transaction; the call to payment ({@link BookingPayments}) after
 * it, outside any transaction.
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    static final String FREE_WITH_PAYMENT = "This travel is free: subscribe without a payment.";
    static final String PAYMENT_NEEDED = "This travel must be paid: a payment is needed.";
    static final String PAYMENT_FOR_ANOTHER_TRAVEL = "This payment is for another travel.";
    static final String PAYMENT_ALREADY_USED = "This payment was already used.";

    private final UserApi users;
    private final TravelApi travels;
    private final BookingWriter writer;
    private final BookingRepository bookings;
    private final TravelSeatsRepository seats;
    private final MyTripsReader trips;
    private final BookingPayments payments;
    private final Clock clock;

    BookingService(UserApi users, TravelApi travels, BookingWriter writer, BookingRepository bookings,
            TravelSeatsRepository seats, MyTripsReader trips, BookingPayments payments, Clock clock) {
        this.users = users;
        this.travels = travels;
        this.writer = writer;
        this.payments = payments;
        this.bookings = bookings;
        this.seats = seats;
        this.trips = trips;
        this.clock = clock;
    }

    /**
     * {@code POST /api/bookings}. Without {@code userId}: subscribe myself, with or
     * without a payment. With it: an ADMIN adds a traveler (phase 1 rules, no
     * payment). Checks in the contract's order: 400 ({@code userId} and
     * {@code paymentId} together), 403, 404 (user, travel), then 409.
     */
    public Subscription add(Caller caller, UUID travelId, UUID userId, UUID paymentId) {
        if (userId != null && paymentId != null) {
            throw new BookingBadRequestException("Send userId or paymentId, not both.");
        }
        if (userId == null) {
            return subscribe(caller, travelId, paymentId);
        }
        if (!caller.isAdmin()) {
            throw new BookingForbiddenException("Only an ADMIN can add another traveler.");
        }
        return Subscription.created(addTraveler(travelId, userId));
    }

    /**
     * Subscribe myself. Does not ask the user service: the caller's token is
     * enough.
     * <ul>
     * <li>A: a booking already has this {@code paymentId}: finish it, without a
     * call to travel and without checking the price, the date or the places again
     * (the money may already be taken).</li>
     * <li>B: a new subscription: today's checks, then the price. A free travel is
     * confirmed at once; a paid one takes the place as {@code PENDING}, then the
     * money is captured.</li>
     * </ul>
     */
    private Subscription subscribe(Caller caller, UUID travelId, UUID paymentId) {
        if (paymentId != null) {
            Optional<Booking> existing = bookings.findByPaymentId(paymentId);
            if (existing.isPresent()) {
                return resend(caller, travelId, paymentId, existing.get());
            }
        }
        TravelInfo travel = travels.get(travelId);
        if (caller.id().equals(travel.managerId())) {
            throw new BookingConflictException("You manage this travel: you can't subscribe to it.");
        }
        if (!ThreeDayRule.allows(travel.startDate(), today())) {
            throw new BookingConflictException(
                    "Subscriptions close " + ThreeDayRule.DAYS + " days before the travel starts.");
        }
        requireNotStarted(travel);
        if (travel.price() == null) {
            // Free by default would give a paid trip away: no subscription without a price.
            log.warn("travel {} sent no price: subscription answered with 503", travelId);
            throw new DependencyUnavailableException("travel", null);
        }
        boolean free = travel.price().signum() == 0;
        if (free && paymentId != null) {
            throw new BookingConflictException(FREE_WITH_PAYMENT);
        }
        if (!free && paymentId == null) {
            throw new BookingConflictException(PAYMENT_NEEDED);
        }
        if (free) {
            return Subscription.created(writer.add(travel, caller.id()));
        }
        BookingWriter.Pending pending = writer.addPending(travel, caller.id(), paymentId, travel.price());
        if (!pending.created()) {
            // An identical request took the place first: continue as A.
            return resend(caller, travelId, paymentId, pending.booking());
        }
        return payments.capture(pending.booking(), true);
    }

    /** A: this {@code paymentId} already has a booking. */
    private Subscription resend(Caller caller, UUID travelId, UUID paymentId, Booking booking) {
        if (!caller.id().equals(booking.getUserId())) {
            // Same answer as an unknown payment: don't tell that it exists.
            throw PaymentNotFoundException.unknown(paymentId);
        }
        if (!booking.getTravelId().equals(travelId)) {
            throw new BookingConflictException(PAYMENT_FOR_ANOTHER_TRAVEL);
        }
        return switch (booking.getStatus()) {
            case CONFIRMED -> new Subscription(booking, Subscription.Result.RESENT);
            case CANCELLED -> throw new BookingConflictException(PAYMENT_ALREADY_USED);
            case PENDING -> payments.capture(booking, false);
        };
    }

    /** No 3-day rule here: an ADMIN can add a traveler until the travel starts. */
    private Booking addTraveler(UUID travelId, UUID userId) {
        UserInfo user = users.get(userId);
        TravelInfo travel = travels.get(travelId);
        requireNotStarted(travel);
        if (!user.isTraveler()) {
            throw new BookingConflictException("User " + userId + " is not a TRAVELER.");
        }
        return writer.add(travel, userId);
    }

    /**
     * {@code DELETE /api/bookings/{id}}: the booking becomes {@code CANCELLED} and
     * its place is free. The row stays.
     * <ul>
     * <li>The subscriber: 3 or more days left.</li>
     * <li>The travel's manager or an ADMIN: until the travel starts (starting today
     * is still allowed). If someone is both, the wider right applies.</li>
     * <li>Already cancelled: nothing changes (204), checked after the 403 and
     * before the date.</li>
     * <li>Travel gone (travel answers 404): the subscriber and an ADMIN can still
     * cancel, a manager can't be recognised and gets 403.</li>
     * <li>A booking with a payment is refunded first ({@link BookingPayments}).
     * {@code amount_paid} and {@code paid_with} stay after the cancel.</li>
     * </ul>
     */
    public void cancel(Caller caller, UUID id) {
        Booking booking = bookings.findById(id).orElseThrow(() -> new BookingNotFoundException(id));
        boolean subscriber = caller.id().equals(booking.getUserId());
        if (!subscriber && caller.isTravelerOnly()) {
            // A TRAVELER manages no travel: no need to ask travel.
            throw new BookingForbiddenException("This booking is not yours.");
        }
        boolean cancelled = booking.getStatus() == BookingStatus.CANCELLED;
        if (cancelled && (subscriber || caller.isAdmin())) {
            return;
        }
        Optional<TravelInfo> travel = findTravel(booking.getTravelId());
        boolean staff = caller.isAdmin() || travel.map(t -> caller.id().equals(t.managerId())).orElse(false);
        if (!staff && !subscriber) {
            throw new BookingForbiddenException("This booking is not on one of your travels.");
        }
        if (cancelled) {
            return;
        }
        if (travel.isPresent()) {
            LocalDate start = travel.get().startDate();
            if (staff) {
                requireNotStarted(travel.get());
            } else if (!ThreeDayRule.allows(start, today())) {
                throw new BookingConflictException(
                        "Too late to cancel: the travel starts in less than " + ThreeDayRule.DAYS + " days.");
            }
        }
        // Refund first, cancel after: if the refund fails, 503 and nothing changes. If
        // booking stops in between, the same cancel again is safe: payment refunds
        // once.
        payments.refundBeforeCancel(booking);
        writer.cancel(booking.getId(), booking.getTravelId());
    }

    /**
     * {@code GET /api/bookings/{id}}: the subscriber or an ADMIN, without a call to
     * travel. A manager: only on their own travel, 403 if the travel is gone. A
     * TRAVELER who is not the subscriber: 403 without a call to travel.
     */
    public Booking get(Caller caller, UUID id) {
        Booking booking = bookings.findById(id).orElseThrow(() -> new BookingNotFoundException(id));
        if (caller.isAdmin() || caller.id().equals(booking.getUserId())) {
            return booking;
        }
        if (caller.isTravelerOnly()) {
            throw new BookingForbiddenException("This booking is not yours.");
        }
        boolean manager = findTravel(booking.getTravelId()).map(t -> caller.id().equals(t.managerId())).orElse(false);
        if (!manager) {
            throw new BookingForbiddenException("This booking is not on one of your travels.");
        }
        return booking;
    }

    /**
     * {@code GET /api/bookings?travelId=}: the subscriber list, active bookings
     * only, oldest first. An ADMIN gets it without a call to travel (an unknown
     * travel gives an empty list, as in phase 1); a manager only for their own
     * travel (404 unknown, 403 not theirs).
     */
    public List<Booking> listForTravel(Caller caller, UUID travelId) {
        if (!caller.isAdmin()) {
            TravelInfo travel = travels.get(travelId);
            if (!caller.id().equals(travel.managerId())) {
                throw new BookingForbiddenException("This travel is not one of yours.");
            }
        }
        return bookings.findActiveByTravelId(travelId);
    }

    /**
     * {@code GET /api/bookings/me}: all my bookings, from booking's copies of the
     * travels, no call to travel. {@code canCancel}: active, the travel not
     * deleted, and the 3-day rule on the copy's start date.
     */
    public List<MyTripView> myTrips(Caller caller) {
        LocalDate today = today();
        return trips.forUser(caller.id()).stream()
                .map(trip -> new MyTripView(trip, trip.isActive() && trip.travel() != null && !trip.travelDeleted()
                        && ThreeDayRule.allows(trip.travel().startDate(), today)))
                .toList();
    }

    /** A row of My trips and whether the Cancel button shows. */
    public record MyTripView(MyTrip trip, boolean canCancel) {
    }

    /**
     * {@code GET /api/bookings/places?travelId=}: capacity from travel (404
     * unknown), places taken from {@code travel_seats} (no row: 0). Never below 0,
     * even when the capacity was lowered below the places taken.
     */
    public Places places(UUID travelId) {
        TravelInfo travel = travels.get(travelId);
        int taken = seats.findById(travelId).map(TravelSeats::getBooked).orElse(0);
        return new Places(travelId, travel.capacity(), Math.max(0, travel.capacity() - taken));
    }

    public record Places(UUID travelId, int capacity, int placesLeft) {
    }

    /**
     * {@code GET /internal/bookings/active}: active bookings, 0 for an unknown
     * travel.
     */
    @Transactional(readOnly = true)
    public long activeCount(UUID travelId) {
        return bookings.countActiveByTravelId(travelId);
    }

    /** Empty when travel answers 404. No answer at all is still a 503. */
    private Optional<TravelInfo> findTravel(UUID travelId) {
        try {
            return Optional.of(travels.get(travelId));
        } catch (RemoteNotFoundException _) {
            return Optional.empty();
        }
    }

    private void requireNotStarted(TravelInfo travel) {
        if (travel.startDate().isBefore(today())) {
            throw new BookingConflictException("This travel has already started.");
        }
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
