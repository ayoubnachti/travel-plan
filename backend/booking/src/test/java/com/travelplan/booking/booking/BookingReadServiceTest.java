package com.travelplan.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.travelplan.booking.booking.BookingService.MyTripView;
import com.travelplan.booking.booking.BookingService.Places;
import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.client.TravelApi;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.client.UserApi;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The read routes of TP-103 part B: one booking, the subscriber list, My trips
 * and places left, each with each role, own and not own. Today is 2026-12-14
 * (UTC).
 */
class BookingReadServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
    private static final UUID TRAVEL = UUID.randomUUID();
    private static final UUID TRAVELER = UUID.randomUUID();
    private static final UUID MANAGER = UUID.randomUUID();
    private static final UUID OTHER_MANAGER = UUID.randomUUID();

    private static final Caller AS_TRAVELER = new Caller(TRAVELER, "TRAVELER");
    private static final Caller AS_OTHER_TRAVELER = new Caller(UUID.randomUUID(), "TRAVELER");
    private static final Caller AS_MANAGER = new Caller(MANAGER, "TRAVEL_MANAGER");
    private static final Caller AS_OTHER_MANAGER = new Caller(OTHER_MANAGER, "TRAVEL_MANAGER");
    private static final Caller AS_ADMIN = new Caller(UUID.randomUUID(), "ADMIN");

    private final TravelApi travels = mock(TravelApi.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final TravelSeatsRepository seats = mock(TravelSeatsRepository.class);
    private final MyTripsReader trips = mock(MyTripsReader.class);
    private final BookingService service = new BookingService(mock(UserApi.class), travels, mock(BookingWriter.class),
            bookings, seats, trips, mock(BookingPayments.class),
            Clock.fixed(Instant.parse("2026-12-14T23:59:00Z"), ZoneOffset.UTC));

    // --- Reading one booking by its id (GET on the bookings route with an id)

    @Test
    void getUnknownGives404() {
        UUID id = UUID.randomUUID();
        given(bookings.findById(id)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(AS_ADMIN, id)).isInstanceOf(BookingNotFoundException.class);
    }

    @Test
    void subscriberReadsTheirBookingWithoutAskingTravel() {
        Booking booking = bookingOf(TRAVELER);

        assertThat(service.get(AS_TRAVELER, booking.getId())).isSameAs(booking);
        verifyNoInteractions(travels);
    }

    @Test
    void adminReadsAnyBookingWithoutAskingTravel() {
        Booking booking = bookingOf(TRAVELER);

        assertThat(service.get(AS_ADMIN, booking.getId())).isSameAs(booking);
        verifyNoInteractions(travels);
    }

    @Test
    void otherTravelerGets403WithoutAskingTravel() {
        Booking booking = bookingOf(TRAVELER);

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.get(AS_OTHER_TRAVELER, bookingId))
                .isInstanceOf(BookingForbiddenException.class);
        verifyNoInteractions(travels);
    }

    @Test
    void managerReadsABookingOnTheirTravel() {
        Booking booking = bookingOf(TRAVELER);
        travel(10, 5);

        assertThat(service.get(AS_MANAGER, booking.getId())).isSameAs(booking);
    }

    @Test
    void managerOnAnotherManagersTravelGets403() {
        Booking booking = bookingOf(TRAVELER);
        travel(10, 5);

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.get(AS_OTHER_MANAGER, bookingId))
                .isInstanceOf(BookingForbiddenException.class);
    }

    @Test
    void managerReadsTheirOwnBookingOnAnotherManagersTravel() {
        Booking booking = bookingOf(OTHER_MANAGER);

        assertThat(service.get(AS_OTHER_MANAGER, booking.getId())).isSameAs(booking);
        verifyNoInteractions(travels);
    }

    @Test
    void managerWhenTheTravelIsGoneGets403() {
        Booking booking = bookingOf(TRAVELER);
        given(travels.get(TRAVEL)).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.get(AS_MANAGER, bookingId)).isInstanceOf(BookingForbiddenException.class);
    }

    /** A deleted user's booking belongs to nobody: only the manager and ADMIN. */
    @Test
    void bookingWithoutAUserGives403ToATravelerWithoutAskingTravel() {
        Booking booking = bookingOf(null);

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.get(AS_TRAVELER, bookingId)).isInstanceOf(BookingForbiddenException.class);
        verifyNoInteractions(travels);
    }

    @Test
    void bookingWithoutAUserIsReadByTheManagerAndAdmin() {
        Booking booking = bookingOf(null);
        travel(10, 5);

        assertThat(service.get(AS_MANAGER, booking.getId())).isSameAs(booking);
        assertThat(service.get(AS_ADMIN, booking.getId())).isSameAs(booking);
        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.get(AS_OTHER_MANAGER, bookingId))
                .isInstanceOf(BookingForbiddenException.class);
    }

    // --- GET /api/bookings?travelId=

    @Test
    void adminGetsTheActiveListWithoutAskingTravel() {
        List<Booking> active = List.of(new Booking(TRAVEL, TRAVELER));
        given(bookings.findActiveByTravelId(TRAVEL)).willReturn(active);

        assertThat(service.listForTravel(AS_ADMIN, TRAVEL)).isSameAs(active);
        verifyNoInteractions(travels);
    }

    @Test
    void adminGetsAnEmptyListForAnUnknownTravel() {
        given(bookings.findActiveByTravelId(TRAVEL)).willReturn(List.of());

        assertThat(service.listForTravel(AS_ADMIN, TRAVEL)).isEmpty();
        verifyNoInteractions(travels);
    }

    @Test
    void managerGetsTheListOfTheirTravel() {
        travel(10, 5);
        List<Booking> active = List.of(new Booking(TRAVEL, TRAVELER));
        given(bookings.findActiveByTravelId(TRAVEL)).willReturn(active);

        assertThat(service.listForTravel(AS_MANAGER, TRAVEL)).isSameAs(active);
    }

    @Test
    void managerOnAnotherManagersTravelListGets403() {
        travel(10, 5);

        assertThatThrownBy(() -> service.listForTravel(AS_OTHER_MANAGER, TRAVEL))
                .isInstanceOf(BookingForbiddenException.class);
    }

    @Test
    void managerOnAnUnknownTravelListGets404() {
        given(travels.get(TRAVEL)).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        assertThatThrownBy(() -> service.listForTravel(AS_MANAGER, TRAVEL)).isInstanceOf(RemoteNotFoundException.class);
    }

    // --- GET /api/bookings/me

    @Test
    void myTripsKeepsTheReadersOrderAndAppliesTheThreeDayRuleOnTheCopy() {
        MyTrip in4 = trip(BookingStatus.CONFIRMED, 4, false);
        MyTrip in3 = trip(BookingStatus.CONFIRMED, 3, false);
        MyTrip in2 = trip(BookingStatus.CONFIRMED, 2, false);
        MyTrip past = trip(BookingStatus.CONFIRMED, -10, false);
        given(trips.forUser(TRAVELER)).willReturn(List.of(in4, in3, in2, past));

        assertThat(service.myTrips(AS_TRAVELER)).extracting(MyTripView::trip).containsExactly(in4, in3, in2, past);
        assertThat(service.myTrips(AS_TRAVELER)).extracting(MyTripView::canCancel).containsExactly(true, true, false,
                false);
    }

    @Test
    void cancelledBookingCanNotBeCancelled() {
        given(trips.forUser(TRAVELER)).willReturn(List.of(trip(BookingStatus.CANCELLED, 10, false)));

        assertThat(service.myTrips(AS_TRAVELER)).extracting(MyTripView::canCancel).containsExactly(false);
    }

    @Test
    void bookingWithoutACopyHasNoTravelAndCanNotBeCancelled() {
        MyTrip noCopy = new MyTrip(UUID.randomUUID(), TRAVEL, TRAVELER, Instant.now(), BookingStatus.CONFIRMED,
                BigDecimal.ZERO, null, null, null, null, false);
        given(trips.forUser(TRAVELER)).willReturn(List.of(noCopy));

        assertThat(service.myTrips(AS_TRAVELER)).singleElement().satisfies(view -> {
            assertThat(view.trip().travel()).isNull();
            assertThat(view.canCancel()).isFalse();
        });
    }

    @Test
    void deletedTravelWithDetailsShowsTheTravelButCanNotBeCancelled() {
        given(trips.forUser(TRAVELER)).willReturn(List.of(trip(BookingStatus.CONFIRMED, 10, true)));

        assertThat(service.myTrips(AS_TRAVELER)).singleElement().satisfies(view -> {
            assertThat(view.trip().travel()).isNotNull();
            assertThat(view.canCancel()).isFalse();
        });
    }

    @Test
    void myTripsNeverAsksTravel() {
        given(trips.forUser(TRAVELER)).willReturn(List.of(trip(BookingStatus.CONFIRMED, 10, false)));

        service.myTrips(AS_TRAVELER);

        verifyNoInteractions(travels);
    }

    // --- GET /api/bookings/places?travelId=

    @Test
    void placesLeftIsCapacityMinusPlacesTaken() {
        travel(10, 12);
        TravelSeats row = new TravelSeats(TRAVEL);
        row.tryBook(12);
        row.tryBook(12);
        given(seats.findById(TRAVEL)).willReturn(Optional.of(row));

        assertThat(service.places(TRAVEL)).isEqualTo(new Places(TRAVEL, 12, 10));
    }

    @Test
    void noSeatsRowMeansNoPlaceTaken() {
        travel(10, 12);
        given(seats.findById(TRAVEL)).willReturn(Optional.empty());

        assertThat(service.places(TRAVEL)).isEqualTo(new Places(TRAVEL, 12, 12));
    }

    /** The capacity was lowered in travel below the places already taken. */
    @Test
    void placesLeftIsNeverBelowZero() {
        travel(10, 1);
        TravelSeats row = new TravelSeats(TRAVEL);
        row.tryBook(5);
        row.tryBook(5);
        row.tryBook(5);
        given(seats.findById(TRAVEL)).willReturn(Optional.of(row));

        assertThat(service.places(TRAVEL)).isEqualTo(new Places(TRAVEL, 1, 0));
    }

    @Test
    void placesOfAnUnknownTravelGives404() {
        given(travels.get(TRAVEL)).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        assertThatThrownBy(() -> service.places(TRAVEL)).isInstanceOf(RemoteNotFoundException.class);
    }

    // --- GET /internal/bookings/active

    @Test
    void activeCountComesFromTheActiveBookings() {
        given(bookings.countActiveByTravelId(TRAVEL)).willReturn(3L);

        assertThat(service.activeCount(TRAVEL)).isEqualTo(3);
    }

    private void travel(int daysLeft, int capacity) {
        LocalDate start = TODAY.plusDays(daysLeft);
        given(travels.get(TRAVEL)).willReturn(
                new TravelInfo(TRAVEL, "Desert week", start, start.plusDays(6), capacity, MANAGER, 1, null));
    }

    private Booking bookingOf(UUID userId) {
        Booking booking = new Booking(TRAVEL, userId);
        given(bookings.findById(booking.getId())).willReturn(Optional.of(booking));
        return booking;
    }

    private static MyTrip trip(BookingStatus status, int daysLeft, boolean deleted) {
        LocalDate start = TODAY.plusDays(daysLeft);
        return new MyTrip(UUID.randomUUID(), TRAVEL, TRAVELER, Instant.now(), status, BigDecimal.ZERO, null, null,
                status == BookingStatus.CANCELLED ? Instant.now() : null,
                new MyTrip.Travel("Desert week", start, start.plusDays(6), MANAGER), deleted);
    }
}
