package com.travelplan.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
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
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Subscribe with a payment (parts A and B of {@code POST /api/bookings}) and
 * the refund before a cancel, in the contract's order. The capture and refund
 * tables are in BookingPaymentsTest. Today is 2026-12-14 (UTC).
 */
class BookingServicePaymentTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
    private static final UUID TRAVEL = UUID.randomUUID();
    private static final UUID TRAVELER = UUID.randomUUID();
    private static final UUID MANAGER = UUID.randomUUID();
    private static final UUID PAYMENT = UUID.randomUUID();
    private static final BigDecimal PRICE = new BigDecimal("499.00");

    private static final Caller AS_TRAVELER = new Caller(TRAVELER, "TRAVELER");
    private static final Caller AS_MANAGER = new Caller(MANAGER, "TRAVEL_MANAGER");
    private static final Caller AS_ADMIN = new Caller(UUID.randomUUID(), "ADMIN");

    private final UserApi users = mock(UserApi.class);
    private final TravelApi travels = mock(TravelApi.class);
    private final BookingWriter writer = mock(BookingWriter.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final BookingPayments payments = mock(BookingPayments.class);
    private final BookingService service = new BookingService(users, travels, writer, bookings,
            mock(TravelSeatsRepository.class), mock(MyTripsReader.class), payments,
            Clock.fixed(Instant.parse("2026-12-14T23:59:00Z"), ZoneOffset.UTC));

    // --- 400 before 403

    @Test
    void userIdAndPaymentIdTogetherGive400BeforeThe403() {
        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, TRAVELER, PAYMENT))
                .isInstanceOf(BookingBadRequestException.class);
        verifyNoInteractions(users, travels, writer, bookings, payments);
    }

    @Test
    void userIdAndPaymentIdTogetherGive400EvenForAnAdmin() {
        assertThatThrownBy(() -> service.add(AS_ADMIN, TRAVEL, TRAVELER, PAYMENT))
                .isInstanceOf(BookingBadRequestException.class);
        verifyNoInteractions(users, travels, writer, payments);
    }

    // --- A: this paymentId already has a booking (no call to travel)

    @Test
    void paymentOfSomeoneElseGives404WithTheTextOfAnUnknownPayment() {
        existing(Booking.pending(TRAVEL, UUID.randomUUID(), PAYMENT, PRICE));

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, PAYMENT))
                .isInstanceOf(PaymentNotFoundException.class).hasMessage("Payment '" + PAYMENT + "' was not found.");
        verifyNoInteractions(travels, writer, payments);
    }

    /** A deleted user's booking is nobody's. */
    @Test
    void paymentOfADeletedUserGives404() {
        existing(Booking.pending(TRAVEL, null, PAYMENT, PRICE));

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, PAYMENT))
                .isInstanceOf(PaymentNotFoundException.class);
    }

    /** "Not yours" comes before "another travel". */
    @Test
    void paymentOfSomeoneElseOnAnotherTravelStillGives404() {
        existing(Booking.pending(UUID.randomUUID(), UUID.randomUUID(), PAYMENT, PRICE));

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, PAYMENT))
                .isInstanceOf(PaymentNotFoundException.class);
    }

    @Test
    void paymentOnAnotherTravelGives409() {
        existing(Booking.pending(UUID.randomUUID(), TRAVELER, PAYMENT, PRICE));

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, PAYMENT))
                .isInstanceOf(BookingConflictException.class).hasMessage("This payment is for another travel.");
        verifyNoInteractions(travels, writer, payments);
    }

    @Test
    void confirmedBookingGives200WithoutCallingPayment() {
        Booking booking = existing(
                withStatus(Booking.pending(TRAVEL, TRAVELER, PAYMENT, PRICE), BookingStatus.CONFIRMED));

        Subscription result = service.add(AS_TRAVELER, TRAVEL, null, PAYMENT);

        assertThat(result).isEqualTo(new Subscription(booking, Subscription.Result.RESENT));
        verifyNoInteractions(travels, writer, payments);
    }

    @Test
    void cancelledBookingGives409PaymentAlreadyUsed() {
        existing(withStatus(Booking.pending(TRAVEL, TRAVELER, PAYMENT, PRICE), BookingStatus.CANCELLED));

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, PAYMENT))
                .isInstanceOf(BookingConflictException.class).hasMessage("This payment was already used.");
        verifyNoInteractions(travels, writer, payments);
    }

    /** No check of the price, the date or the places: only the capture. */
    @Test
    void pendingBookingIsCapturedAgainWithoutAskingTravel() {
        Booking booking = existing(Booking.pending(TRAVEL, TRAVELER, PAYMENT, PRICE));
        Subscription captured = new Subscription(booking, Subscription.Result.RESENT);
        given(payments.capture(booking, false)).willReturn(captured);

        assertThat(service.add(AS_TRAVELER, TRAVEL, null, PAYMENT)).isSameAs(captured);
        verifyNoInteractions(travels, writer);
    }

    // --- B: a new subscription, today's checks first

    @Test
    void unknownTravelGives404AndPaymentIsNotCalled() {
        given(travels.get(TRAVEL)).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, PAYMENT))
                .isInstanceOf(RemoteNotFoundException.class);
        verifyNoInteractions(writer, payments);
    }

    @Test
    void managerOfTheTravelGets409BeforeThePriceChecks() {
        travel(10, null);

        assertThatThrownBy(() -> service.add(AS_MANAGER, TRAVEL, null, PAYMENT))
                .hasMessage("You manage this travel: you can't subscribe to it.");
        verifyNoInteractions(writer, payments);
    }

    @Test
    void threeDayRuleComesBeforeThePriceChecks() {
        travel(2, null);

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, null))
                .hasMessage("Subscriptions close 3 days before the travel starts.");
        verifyNoInteractions(writer, payments);
    }

    @Test
    void travelWithoutAPriceGives503AndNothingIsBooked() {
        travel(10, null);

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, PAYMENT))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageStartingWith("The travel service is not available");
        verifyNoInteractions(writer, payments);
    }

    @Test
    void travelWithoutAPriceAndNoPaymentGives503Too() {
        travel(10, null);

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, null))
                .isInstanceOf(DependencyUnavailableException.class);
        verifyNoInteractions(writer, payments);
    }

    @Test
    void freeTravelWithoutAPaymentIsConfirmedAtOnce() {
        TravelInfo travel = travel(10, BigDecimal.ZERO);
        Booking booking = new Booking(TRAVEL, TRAVELER);
        given(writer.add(travel, TRAVELER)).willReturn(booking);

        assertThat(service.add(AS_TRAVELER, TRAVEL, null, null)).isEqualTo(Subscription.created(booking));
        verifyNoInteractions(payments);
    }

    @Test
    void freeTravelWithAPaymentGives409() {
        travel(10, new BigDecimal("0.00"));

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, PAYMENT))
                .isInstanceOf(BookingConflictException.class)
                .hasMessage("This travel is free: subscribe without a payment.");
        verifyNoInteractions(writer, payments);
    }

    @Test
    void paidTravelWithoutAPaymentGives409() {
        travel(10, PRICE);

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, null))
                .isInstanceOf(BookingConflictException.class)
                .hasMessage("This travel must be paid: a payment is needed.");
        verifyNoInteractions(writer, payments);
    }

    @Test
    void paidTravelTakesThePlaceAsPendingWithThePriceThenCaptures() {
        TravelInfo travel = travel(10, PRICE);
        Booking booking = Booking.pending(TRAVEL, TRAVELER, PAYMENT, PRICE);
        given(writer.addPending(travel, TRAVELER, PAYMENT, PRICE)).willReturn(new BookingWriter.Pending(booking, true));
        Subscription captured = Subscription.created(booking);
        given(payments.capture(booking, true)).willReturn(captured);

        assertThat(service.add(AS_TRAVELER, TRAVEL, null, PAYMENT)).isSameAs(captured);
        InOrder order = inOrder(bookings, travels, writer, payments);
        order.verify(bookings).findByPaymentId(PAYMENT);
        order.verify(travels).get(TRAVEL);
        order.verify(writer).addPending(travel, TRAVELER, PAYMENT, PRICE);
        order.verify(payments).capture(booking, true);
    }

    /** A check under the lock fails (full, already subscribed): no capture. */
    @Test
    void fullTravelGives409AndPaymentIsNotCalled() {
        TravelInfo travel = travel(10, PRICE);
        given(writer.addPending(travel, TRAVELER, PAYMENT, PRICE))
                .willThrow(new BookingConflictException("This travel is full (capacity 5)."));

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, PAYMENT))
                .isInstanceOf(BookingConflictException.class);
        verifyNoInteractions(payments);
    }

    /** An identical request took the place first: continue as A. */
    @Test
    void identicalRequestFoundUnderTheLockContinuesAsAResend() {
        TravelInfo travel = travel(10, PRICE);
        Booking booking = Booking.pending(TRAVEL, TRAVELER, PAYMENT, PRICE);
        given(writer.addPending(travel, TRAVELER, PAYMENT, PRICE))
                .willReturn(new BookingWriter.Pending(booking, false));
        Subscription captured = new Subscription(booking, Subscription.Result.RESENT);
        given(payments.capture(booking, false)).willReturn(captured);

        assertThat(service.add(AS_TRAVELER, TRAVEL, null, PAYMENT)).isSameAs(captured);
        verify(payments, never()).capture(booking, true);
    }

    @Test
    void paymentFoundUnderTheLockOnSomeoneElseGives404() {
        TravelInfo travel = travel(10, PRICE);
        Booking theirs = Booking.pending(TRAVEL, UUID.randomUUID(), PAYMENT, PRICE);
        given(writer.addPending(travel, TRAVELER, PAYMENT, PRICE)).willReturn(new BookingWriter.Pending(theirs, false));

        assertThatThrownBy(() -> service.add(AS_TRAVELER, TRAVEL, null, PAYMENT))
                .isInstanceOf(PaymentNotFoundException.class);
        verifyNoInteractions(payments);
    }

    /** The ADMIN's add keeps priceOrZero(): no payment, no 503. */
    @Test
    void adminAddsATravelerToATravelWithoutAPrice() {
        TravelInfo travel = travel(10, null);
        given(users.get(TRAVELER)).willReturn(new UserInfo(TRAVELER, "TRAVELER"));
        Booking booking = new Booking(TRAVEL, TRAVELER);
        given(writer.add(travel, TRAVELER)).willReturn(booking);

        assertThat(service.add(AS_ADMIN, TRAVEL, TRAVELER, null)).isEqualTo(Subscription.created(booking));
        verifyNoInteractions(payments);
    }

    // --- cancel: refund first

    @Test
    void cancelRefundsFirstThenCancels() {
        Booking booking = stored(
                withStatus(Booking.pending(TRAVEL, TRAVELER, PAYMENT, PRICE), BookingStatus.CONFIRMED));
        travel(10, PRICE);

        service.cancel(AS_TRAVELER, booking.getId());

        InOrder order = inOrder(payments, writer);
        order.verify(payments).refundBeforeCancel(booking);
        order.verify(writer).cancel(booking.getId(), TRAVEL);
    }

    @Test
    void refundFailingGives503AndNothingIsCancelled() {
        Booking booking = stored(
                withStatus(Booking.pending(TRAVEL, TRAVELER, PAYMENT, PRICE), BookingStatus.CONFIRMED));
        travel(10, PRICE);
        willThrow(new RefundFailedException()).given(payments).refundBeforeCancel(booking);
        UUID bookingId = booking.getId();

        assertThatThrownBy(() -> service.cancel(AS_TRAVELER, bookingId)).isInstanceOf(RefundFailedException.class);
        verify(writer, never()).cancel(any(), any());
    }

    /** A check that fails (too late) never asks for a refund. */
    @Test
    void tooLateToCancelDoesNotAskForARefund() {
        Booking booking = stored(
                withStatus(Booking.pending(TRAVEL, TRAVELER, PAYMENT, PRICE), BookingStatus.CONFIRMED));
        travel(2, PRICE);
        UUID bookingId = booking.getId();

        assertThatThrownBy(() -> service.cancel(AS_TRAVELER, bookingId)).isInstanceOf(BookingConflictException.class);
        verifyNoInteractions(payments);
    }

    /** Sending the cancel again: already cancelled, no second refund call. */
    @Test
    void alreadyCancelledDoesNotAskForARefund() {
        Booking booking = stored(
                withStatus(Booking.pending(TRAVEL, TRAVELER, PAYMENT, PRICE), BookingStatus.CANCELLED));

        service.cancel(AS_TRAVELER, booking.getId());

        verifyNoInteractions(payments);
    }

    private TravelInfo travel(int daysLeft, BigDecimal price) {
        LocalDate start = TODAY.plusDays(daysLeft);
        TravelInfo travel = new TravelInfo(TRAVEL, "Desert week", start, start.plusDays(6), 5, MANAGER, 1, price);
        given(travels.get(TRAVEL)).willReturn(travel);
        return travel;
    }

    private Booking existing(Booking booking) {
        given(bookings.findByPaymentId(PAYMENT)).willReturn(Optional.of(booking));
        return booking;
    }

    private Booking stored(Booking booking) {
        given(bookings.findById(booking.getId())).willReturn(Optional.of(booking));
        return booking;
    }

    private static Booking withStatus(Booking booking, BookingStatus status) {
        ReflectionTestUtils.setField(booking, "status", status);
        if (status == BookingStatus.CANCELLED) {
            ReflectionTestUtils.setField(booking, "cancelledAt", Instant.parse("2026-12-10T08:00:00Z"));
        }
        return booking;
    }
}
