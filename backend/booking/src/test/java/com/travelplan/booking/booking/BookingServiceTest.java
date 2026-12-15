package com.travelplan.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.travelplan.booking.client.TravelApi;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.client.UserApi;
import com.travelplan.booking.client.UserApi.UserInfo;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The checks before a place is taken: TRAVELER role, travel not started. */
class BookingServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
    private static final UUID TRAVEL = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    private final UserApi users = mock(UserApi.class);
    private final TravelApi travels = mock(TravelApi.class);
    private final BookingWriter writer = mock(BookingWriter.class);
    private final BookingService service = new BookingService(users, travels, writer, mock(BookingRepository.class),
            Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void travelerOnAFutureTravelIsBookedWithTheTravelsCapacity() {
        Booking booking = new Booking(TRAVEL, USER);
        given(users.get(USER)).willReturn(new UserInfo(USER, "TRAVELER"));
        given(travels.get(TRAVEL)).willReturn(new TravelInfo(TRAVEL, TODAY, 5));
        given(writer.add(TRAVEL, USER, 5)).willReturn(booking);

        assertThat(service.add(TRAVEL, USER)).isSameAs(booking);
    }

    @Test
    void userWhoIsNotATravelerGives409AndTravelIsNotAsked() {
        given(users.get(USER)).willReturn(new UserInfo(USER, "ADMIN"));

        assertThatThrownBy(() -> service.add(TRAVEL, USER)).isInstanceOf(BookingConflictException.class)
                .hasMessage("User " + USER + " is not a TRAVELER.");
        verifyNoInteractions(travels, writer);
    }

    @Test
    void travelThatStartedYesterdayGives409() {
        given(users.get(USER)).willReturn(new UserInfo(USER, "TRAVELER"));
        given(travels.get(TRAVEL)).willReturn(new TravelInfo(TRAVEL, TODAY.minusDays(1), 5));

        assertThatThrownBy(() -> service.add(TRAVEL, USER)).isInstanceOf(BookingConflictException.class)
                .hasMessage("This travel has already started.");
        verifyNoInteractions(writer);
    }

    @Test
    void removeGoesToTheWriter() {
        UUID id = UUID.randomUUID();

        service.remove(id);

        verify(writer).remove(id);
    }

    @Test
    void unknownBookingGives404() {
        UUID id = UUID.randomUUID();
        BookingRepository bookings = mock(BookingRepository.class);
        BookingService withEmptyRepository = new BookingService(users, travels, writer, bookings, Clock.systemUTC());
        given(bookings.findById(any())).willReturn(Optional.empty());

        assertThatThrownBy(() -> withEmptyRepository.get(id)).isInstanceOf(BookingNotFoundException.class);
    }
}
