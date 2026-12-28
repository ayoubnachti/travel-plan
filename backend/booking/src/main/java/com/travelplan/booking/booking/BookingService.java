package com.travelplan.booking.booking;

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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Subscriptions (docs/contracts.md section 4). Checks the caller, the user and
 * the travel through their services, then lets {@link BookingWriter} change the
 * database under the travel's row lock. The calls to travel and user happen
 * before that transaction.
 */
@Service
public class BookingService {

    private final UserApi users;
    private final TravelApi travels;
    private final BookingWriter writer;
    private final BookingRepository bookings;
    private final TravelSeatsRepository seats;
    private final MyTripsReader trips;
    private final Clock clock;

    BookingService(UserApi users, TravelApi travels, BookingWriter writer, BookingRepository bookings,
            TravelSeatsRepository seats, MyTripsReader trips, Clock clock) {
        this.users = users;
        this.travels = travels;
        this.writer = writer;
        this.bookings = bookings;
        this.seats = seats;
        this.trips = trips;
        this.clock = clock;
    }

    /**
     * {@code POST /api/bookings}. Without {@code userId}: subscribe myself. With
     * it: an ADMIN adds a traveler (phase 1 rules). Checks in the contract's order:
     * 403, 404 (user, travel), then 409.
     */
    public Booking add(Caller caller, UUID travelId, UUID userId) {
        if (userId == null) {
            return subscribe(caller, travelId);
        }
        if (!caller.isAdmin()) {
            throw new BookingForbiddenException("Only an ADMIN can add another traveler.");
        }
        return addTraveler(travelId, userId);
    }

    /** Does not ask the user service: the caller's token is enough. */
    private Booking subscribe(Caller caller, UUID travelId) {
        TravelInfo travel = travels.get(travelId);
        if (caller.id().equals(travel.managerId())) {
            throw new BookingConflictException("You manage this travel: you can't subscribe to it.");
        }
        if (!ThreeDayRule.allows(travel.startDate(), today())) {
            throw new BookingConflictException(
                    "Subscriptions close " + ThreeDayRule.DAYS + " days before the travel starts.");
        }
        requireNotStarted(travel);
        return writer.add(travel, caller.id());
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
        // L7: refund a paid booking here, before the cancel. If the refund fails,
        // answer 503 and change nothing (docs/contracts.md section 4).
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
