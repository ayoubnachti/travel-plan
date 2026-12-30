package com.travelplan.booking.booking;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.travelplan.booking.client.DependencyUnavailableException;
import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.client.TravelApi;
import com.travelplan.booking.client.TravelApi.TravelInfo;
import com.travelplan.booking.client.UserApi;
import com.travelplan.booking.client.UserApi.UserInfo;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The rules of subscribe and cancel (the read routes: BookingReadServiceTest):
 * who may subscribe or cancel, the 3-day rule and the start date, in the
 * contract's order. Today is 2026-12-14 (UTC).
 */
class BookingServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
    private static final UUID TRAVEL = UUID.randomUUID();
    private static final UUID TRAVELER = UUID.randomUUID();
    private static final UUID MANAGER = UUID.randomUUID();
    private static final UUID OTHER_MANAGER = UUID.randomUUID();
    private static final UUID ADMIN_ID = UUID.randomUUID();

    private static final Caller AS_TRAVELER = new Caller(TRAVELER, "TRAVELER");
    private static final Caller AS_MANAGER = new Caller(MANAGER, "TRAVEL_MANAGER");
    private static final Caller AS_OTHER_MANAGER = new Caller(OTHER_MANAGER, "TRAVEL_MANAGER");
    private static final Caller AS_ADMIN = new Caller(ADMIN_ID, "ADMIN");

    private final UserApi users = mock(UserApi.class);
    private final TravelApi travels = mock(TravelApi.class);
    private final BookingWriter writer = mock(BookingWriter.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final BookingPayments payments = mock(BookingPayments.class);
    private final BookingService service = new BookingService(users, travels, writer, bookings,
            mock(TravelSeatsRepository.class), mock(MyTripsReader.class), payments,
            Clock.fixed(Instant.parse("2026-12-14T23:59:00Z"), ZoneOffset.UTC));

    // --- subscribe myself

    @ParameterizedTest
    @ValueSource(ints = {4, 3})
    void subscribeWithThreeOrMoreDaysLeftTakesAPlace(int daysLeft) {
        TravelInfo travel = travelIn(daysLeft);

        service.add(AS_TRAVELER, TRAVEL, null, null);

        verify(writer).add(travel, TRAVELER);
        verifyNoInteractions(users);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 0, -1})
    void subscribeWithFewerThanThreeDaysLeftGives409(int daysLeft) {
        travelIn(daysLeft);

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, null))
                .isInstanceOf(BookingConflictException.class)
                .hasMessage("Subscriptions close 3 days before the travel starts.");
        verifyNoInteractions(writer);
    }

    @Test
    void managerSubscribingToTheirOwnTravelGives409() {
        travelIn(10);

        assertThatThrownBy(() -> service.add(AS_MANAGER, TRAVEL, null, null))
                .isInstanceOf(BookingConflictException.class)
                .hasMessage("You manage this travel: you can't subscribe to it.");
        verifyNoInteractions(writer);
    }

    /** "You manage this travel" comes before the 3-day rule. */
    @Test
    void managerOnTheirOwnTravelTwoDaysAwayGetsTheManagerMessage() {
        travelIn(2);

        assertThatThrownBy(() -> service.add(AS_MANAGER, TRAVEL, null, null))
                .hasMessage("You manage this travel: you can't subscribe to it.");
    }

    @Test
    void managerCanSubscribeToAnotherManagersTravel() {
        TravelInfo travel = travelIn(10);

        service.add(AS_OTHER_MANAGER, TRAVEL, null, null);

        verify(writer).add(travel, OTHER_MANAGER);
    }

    @Test
    void unknownTravelGives404() {
        given(travels.get(TRAVEL)).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, null))
                .isInstanceOf(RemoteNotFoundException.class);
        verifyNoInteractions(writer);
    }

    // --- add a traveler (userId)

    @Test
    void userIdFromATravelerGives403EvenWithTheirOwnId() {
        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, TRAVELER, null))
                .isInstanceOf(BookingForbiddenException.class);
        verifyNoInteractions(users, travels, writer);
    }

    @Test
    void userIdFromAManagerGives403() {
        assertThatThrownBy(() -> service.add(AS_MANAGER, TRAVEL, TRAVELER, null))
                .isInstanceOf(BookingForbiddenException.class);
        verifyNoInteractions(users, travels, writer);
    }

    /** No 3-day rule for an ADMIN who adds a traveler: until the travel starts. */
    @ParameterizedTest
    @ValueSource(ints = {4, 2, 0})
    void adminAddsATravelerUntilTheTravelStarts(int daysLeft) {
        TravelInfo travel = travelIn(daysLeft);
        given(users.get(TRAVELER)).willReturn(new UserInfo(TRAVELER, "TRAVELER"));

        service.add(AS_ADMIN, TRAVEL, TRAVELER, null);

        verify(writer).add(travel, TRAVELER);
    }

    @Test
    void adminAddOnAStartedTravelGives409() {
        travelIn(-1);
        given(users.get(TRAVELER)).willReturn(new UserInfo(TRAVELER, "TRAVELER"));

        assertThatThrownBy(() -> service.add(AS_ADMIN, TRAVEL, TRAVELER, null))
                .isInstanceOf(BookingConflictException.class).hasMessage("This travel has already started.");
        verifyNoInteractions(writer);
    }

    /** "Not a TRAVELER" now comes after the travel is read (404 before 409). */
    @Test
    void adminAddingSomeoneWhoIsNotATravelerGives409AfterTheTravelIsRead() {
        travelIn(10);
        given(users.get(MANAGER)).willReturn(new UserInfo(MANAGER, "TRAVEL_MANAGER"));

        assertThatThrownBy(() -> service.add(AS_ADMIN, TRAVEL, MANAGER, null))
                .isInstanceOf(BookingConflictException.class).hasMessage("User " + MANAGER + " is not a TRAVELER.");
        verify(travels).get(TRAVEL);
        verifyNoInteractions(writer);
    }

    @Test
    void adminAddingANotTravelerToAnUnknownTravelGives404() {
        given(users.get(MANAGER)).willReturn(new UserInfo(MANAGER, "TRAVEL_MANAGER"));
        given(travels.get(TRAVEL)).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        assertThatThrownBy(() -> service.add(AS_ADMIN, TRAVEL, MANAGER, null))
                .isInstanceOf(RemoteNotFoundException.class);
    }

    @Test
    void adminAddingAnUnknownUserGives404AndTravelIsNotAsked() {
        given(users.get(TRAVELER)).willThrow(new RemoteNotFoundException("user", TRAVELER.toString()));

        assertThatThrownBy(() -> service.add(AS_ADMIN, TRAVEL, TRAVELER, null))
                .isInstanceOf(RemoteNotFoundException.class);
        verifyNoInteractions(travels, writer);
    }

    // --- cancel

    @Test
    void cancelUnknownBookingGives404() {
        UUID id = UUID.randomUUID();
        given(bookings.findById(id)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel(AS_ADMIN, id)).isInstanceOf(BookingNotFoundException.class);
        verifyNoInteractions(travels, writer);
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 3})
    void subscriberCancelsWithThreeOrMoreDaysLeft(int daysLeft) {
        Booking booking = bookingOf(TRAVELER);
        travelIn(daysLeft);

        service.cancel(AS_TRAVELER, booking.getId());

        verify(writer).cancel(booking.getId(), TRAVEL);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 0, -1})
    void subscriberCancellingWithFewerThanThreeDaysLeftGives409(int daysLeft) {
        Booking booking = bookingOf(TRAVELER);
        travelIn(daysLeft);

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.cancel(AS_TRAVELER, bookingId)).isInstanceOf(BookingConflictException.class)
                .hasMessage("Too late to cancel: the travel starts in less than 3 days.");
        verifyNoInteractions(writer);
    }

    /**
     * The manager can cancel until the travel starts; starting today still counts.
     */
    @ParameterizedTest
    @ValueSource(ints = {4, 3, 2, 0})
    void managerCancelsOnTheirTravelUntilItStarts(int daysLeft) {
        Booking booking = bookingOf(TRAVELER);
        travelIn(daysLeft);

        service.cancel(AS_MANAGER, booking.getId());

        verify(writer).cancel(booking.getId(), TRAVEL);
    }

    @Test
    void managerCancellingOnAStartedTravelGives409() {
        Booking booking = bookingOf(TRAVELER);
        travelIn(-1);

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.cancel(AS_MANAGER, bookingId)).isInstanceOf(BookingConflictException.class)
                .hasMessage("This travel has already started.");
        verifyNoInteractions(writer);
    }

    @Test
    void managerOnAnotherManagersTravelGives403() {
        Booking booking = bookingOf(TRAVELER);
        travelIn(10);

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.cancel(AS_OTHER_MANAGER, bookingId))
                .isInstanceOf(BookingForbiddenException.class);
        verifyNoInteractions(writer);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 0})
    void adminCancelsUntilTheTravelStarts(int daysLeft) {
        Booking booking = bookingOf(TRAVELER);
        travelIn(daysLeft);

        service.cancel(AS_ADMIN, booking.getId());

        verify(writer).cancel(booking.getId(), TRAVEL);
    }

    @Test
    void adminCancellingOnAStartedTravelGives409() {
        Booking booking = bookingOf(TRAVELER);
        travelIn(-1);

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.cancel(AS_ADMIN, bookingId)).isInstanceOf(BookingConflictException.class);
        verifyNoInteractions(writer);
    }

    @Test
    void travelerWhoIsNotTheSubscriberGets403WithoutAskingTravel() {
        Booking booking = bookingOf(UUID.randomUUID());

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.cancel(AS_TRAVELER, bookingId)).isInstanceOf(BookingForbiddenException.class)
                .hasMessage("This booking is not yours.");
        verifyNoInteractions(travels, writer);
    }

    /** Subscriber and manager at once (e.g. after a reassign): the wider right. */
    @Test
    void subscriberWhoAlsoManagesTheTravelGetsTheManagersRight() {
        Booking booking = bookingOf(MANAGER);
        travelIn(1);

        service.cancel(AS_MANAGER, booking.getId());

        verify(writer).cancel(booking.getId(), TRAVEL);
    }

    @Test
    void alreadyCancelledByTheSubscriberGives204WithoutAskingTravel() {
        Booking booking = cancelled(bookingOf(TRAVELER));

        service.cancel(AS_TRAVELER, booking.getId());

        verifyNoInteractions(travels, writer);
    }

    /**
     * Checked before the date: a cancelled booking on a started travel is still
     * 204.
     */
    @Test
    void alreadyCancelledByTheManagerGives204EvenAfterTheStart() {
        Booking booking = cancelled(bookingOf(TRAVELER));
        travelIn(-5);

        service.cancel(AS_MANAGER, booking.getId());

        verify(writer, never()).cancel(any(), any());
    }

    /** Checked after the 403. */
    @Test
    void alreadyCancelledBookingOfSomeoneElseStillGives403() {
        Booking booking = cancelled(bookingOf(TRAVELER));
        travelIn(10);

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.cancel(AS_OTHER_MANAGER, bookingId))
                .isInstanceOf(BookingForbiddenException.class);
    }

    @Test
    void travelGoneTheSubscriberCanStillCancel() {
        Booking booking = bookingOf(TRAVELER);
        travelGone();

        service.cancel(AS_TRAVELER, booking.getId());

        verify(writer).cancel(booking.getId(), TRAVEL);
    }

    @Test
    void travelGoneAdminCanStillCancel() {
        Booking booking = bookingOf(TRAVELER);
        travelGone();

        service.cancel(AS_ADMIN, booking.getId());

        verify(writer).cancel(booking.getId(), TRAVEL);
    }

    @Test
    void travelGoneAManagerGets403() {
        Booking booking = bookingOf(TRAVELER);
        travelGone();

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.cancel(AS_MANAGER, bookingId)).isInstanceOf(BookingForbiddenException.class);
        verifyNoInteractions(writer);
    }

    @Test
    void travelNotAnsweringGives503AndNothingChanges() {
        Booking booking = bookingOf(TRAVELER);
        given(travels.get(TRAVEL)).willThrow(new DependencyUnavailableException("travel", null));

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.cancel(AS_TRAVELER, bookingId))
                .isInstanceOf(DependencyUnavailableException.class);
        verifyNoInteractions(writer);
    }

    /** A deleted user's booking belongs to nobody: only the manager and ADMIN. */
    @Test
    void bookingWithoutAUserCanNotBeCancelledByATraveler() {
        Booking booking = bookingOf(null);

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.cancel(AS_TRAVELER, bookingId)).isInstanceOf(BookingForbiddenException.class);
        verifyNoInteractions(travels, writer);
    }

    @Test
    void bookingWithoutAUserIsCancelledByTheManagerButNotByAnother() {
        Booking booking = bookingOf(null);
        travelIn(10);

        UUID bookingId = booking.getId();
        assertThatThrownBy(() -> service.cancel(AS_OTHER_MANAGER, bookingId))
                .isInstanceOf(BookingForbiddenException.class);
        service.cancel(AS_MANAGER, booking.getId());

        verify(writer).cancel(booking.getId(), TRAVEL);
    }

    private TravelInfo travelIn(int daysLeft) {
        LocalDate start = TODAY.plusDays(daysLeft);
        TravelInfo travel = new TravelInfo(TRAVEL, "Desert week", start, start.plusDays(6), 5, MANAGER, 1,
                BigDecimal.ZERO);
        given(travels.get(TRAVEL)).willReturn(travel);
        return travel;
    }

    private void travelGone() {
        given(travels.get(TRAVEL)).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));
    }

    private Booking bookingOf(UUID userId) {
        Booking booking = new Booking(TRAVEL, userId);
        given(bookings.findById(booking.getId())).willReturn(Optional.of(booking));
        return booking;
    }

    private static Booking cancelled(Booking booking) {
        ReflectionTestUtils.setField(booking, "status", BookingStatus.CANCELLED);
        ReflectionTestUtils.setField(booking, "cancelledAt", Instant.parse("2026-12-10T08:00:00Z"));
        return booking;
    }
}
