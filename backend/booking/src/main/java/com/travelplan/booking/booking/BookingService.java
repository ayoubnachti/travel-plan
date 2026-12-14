package com.travelplan.booking.booking;

import com.travelplan.booking.client.TravelApi;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.client.UserApi;
import com.travelplan.booking.client.UserApi.UserInfo;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Travelers per travel (ADR-002): a traveler is a TRAVELER user with a booking.
 * Checks the user and the travel through their services, then lets
 * {@link BookingWriter} take a place under the row lock.
 */
@Service
public class BookingService {

    private final UserApi users;
    private final TravelApi travels;
    private final BookingWriter writer;
    private final BookingRepository bookings;
    private final Clock clock;

    BookingService(UserApi users, TravelApi travels, BookingWriter writer, BookingRepository bookings, Clock clock) {
        this.users = users;
        this.travels = travels;
        this.writer = writer;
        this.bookings = bookings;
        this.clock = clock;
    }

    public Booking add(UUID travelId, UUID userId) {
        UserInfo user = users.get(userId);
        if (!user.isTraveler()) {
            throw new BookingConflictException("User " + userId + " is not a TRAVELER.");
        }
        TravelInfo travel = travels.get(travelId);
        if (travel.startDate().isBefore(LocalDate.now(clock))) {
            throw new BookingConflictException("This travel has already started.");
        }
        return writer.add(travelId, userId, travel.capacity());
    }

    @Transactional(readOnly = true)
    public Booking get(UUID id) {
        return bookings.findById(id).orElseThrow(() -> new BookingNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<Booking> listForTravel(UUID travelId) {
        return bookings.findByTravelIdOrderByCreatedAtAsc(travelId);
    }

    public void remove(UUID id) {
        writer.remove(id);
    }
}
