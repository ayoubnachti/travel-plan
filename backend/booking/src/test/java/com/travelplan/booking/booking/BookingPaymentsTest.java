package com.travelplan.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.travelplan.booking.client.PaymentApi;
import com.travelplan.booking.client.PaymentApi.CaptureRequest;
import com.travelplan.booking.client.PaymentApi.Captured;
import com.travelplan.booking.client.PaymentApi.Done;
import com.travelplan.booking.client.PaymentApi.NoAnswer;
import com.travelplan.booking.client.PaymentApi.NotPossible;
import com.travelplan.booking.client.PaymentApi.Refunded;
import com.travelplan.booking.client.PaymentApi.Refused;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The capture table (part C of {@code POST /api/bookings}) and the refund table
 * of a cancel. payment and the database writer are mocked: the locks and the
 * "only if still PENDING" SQL are in PaidSubscriptionDatabaseTest.
 */
class BookingPaymentsTest {

    private static final UUID TRAVEL = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID PAYMENT = UUID.randomUUID();
    private static final BigDecimal PRICE = new BigDecimal("499.00");

    private final PaymentApi api = mock(PaymentApi.class);
    private final BookingWriter writer = mock(BookingWriter.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final BookingPayments payments = new BookingPayments(api, writer, bookings);

    private final Booking pending = Booking.pending(TRAVEL, USER, PAYMENT, PRICE);

    // --- capture

    @Test
    void captureSendsTheBookingTheUserTheTravelAndTheAmountDue() {
        given(api.capture(any(), any())).willReturn(new NoAnswer<>("test"));

        payments.capture(pending, true);

        verify(api).capture(PAYMENT, new CaptureRequest(pending.getId(), USER, TRAVEL, PRICE));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void doneConfirmsWithWhatWasPaid201FirstTime200ForAResend(boolean created) {
        captureDone("CARD");
        given(writer.confirmPending(pending.getId(), TRAVEL, PRICE, PaidWith.CARD)).willReturn(true);
        Booking confirmed = withStatus(Booking.pending(TRAVEL, USER, PAYMENT, PRICE), BookingStatus.CONFIRMED);
        given(bookings.findById(pending.getId())).willReturn(Optional.of(confirmed));

        Subscription result = payments.capture(pending, created);

        assertThat(result.booking()).isSameAs(confirmed);
        assertThat(result.result()).isEqualTo(created ? Subscription.Result.CREATED : Subscription.Result.RESENT);
        verify(api, never()).refund(any(), any());
    }

    /** Another request confirmed it while this one captured: normal answer. */
    @Test
    void doneButAlreadyConfirmedByAnotherRequestIsANormalAnswer() {
        captureDone("PAYPAL");
        Booking confirmed = withStatus(Booking.pending(TRAVEL, USER, PAYMENT, PRICE), BookingStatus.CONFIRMED);
        given(bookings.findById(pending.getId())).willReturn(Optional.of(confirmed));

        Subscription result = payments.capture(pending, false);

        assertThat(result.result()).isEqualTo(Subscription.Result.RESENT);
        assertThat(result.booking()).isSameAs(confirmed);
        verify(api, never()).refund(any(), any());
    }

    @Test
    void doneButCancelledDuringTheCaptureRefundsAndGives409() {
        captureDone("PAYPAL");
        Booking cancelled = withStatus(Booking.pending(TRAVEL, USER, PAYMENT, PRICE), BookingStatus.CANCELLED);
        given(bookings.findById(pending.getId())).willReturn(Optional.of(cancelled));
        given(api.refund(PAYMENT, pending.getId())).willReturn(new Done<>(new Refunded("REFUNDED", PRICE, "EUR")));

        assertThatThrownBy(() -> payments.capture(pending, true)).isInstanceOf(BookingConflictException.class)
                .hasMessage("This booking was cancelled.");
        verify(api).refund(PAYMENT, pending.getId());
    }

    @Test
    void doneButTheRowIsGoneRefundsAndGives409() {
        captureDone("PAYPAL");
        given(bookings.findById(pending.getId())).willReturn(Optional.empty());
        given(api.refund(PAYMENT, pending.getId())).willReturn(new Done<>(new Refunded("REFUNDED", PRICE, "EUR")));

        assertThatThrownBy(() -> payments.capture(pending, false)).isInstanceOf(BookingConflictException.class)
                .hasMessage("This booking was cancelled.");
        verify(api).refund(PAYMENT, pending.getId());
    }

    /** The refund gets no answer: an error in the log, and still 409. */
    @Test
    void doneButCancelledAndTheRefundGetsNoAnswerStillGives409() {
        captureDone("PAYPAL");
        given(bookings.findById(pending.getId())).willReturn(Optional.empty());
        given(api.refund(PAYMENT, pending.getId())).willReturn(new NoAnswer<>("timeout"));

        assertThatThrownBy(() -> payments.capture(pending, true)).isInstanceOf(BookingConflictException.class)
                .hasMessage("This booking was cancelled.");
    }

    /** Guard only: the update changes every PENDING row. */
    @Test
    void doneButStillPendingStaysPending() {
        captureDone("PAYPAL");
        given(bookings.findById(pending.getId())).willReturn(Optional.of(pending));

        assertThat(payments.capture(pending, true).result()).isEqualTo(Subscription.Result.PENDING);
        verify(api, never()).refund(any(), any());
    }

    @Test
    void refusedDeletesTheBookingAndGives402WithPaymentsText() {
        given(api.capture(any(), any())).willReturn(new Refused<>("Refused by PayPal."));

        assertThatThrownBy(() -> payments.capture(pending, true)).isInstanceOf(PaymentRefusedException.class)
                .hasMessage("Refused by PayPal.");
        verify(writer).deletePending(pending.getId(), TRAVEL);
        verify(writer, never()).confirmPending(any(), any(), any(), any());
    }

    @Test
    void refusedWithoutADetailGivesOurOwnText() {
        given(api.capture(any(), any())).willReturn(new Refused<>(null));

        assertThatThrownBy(() -> payments.capture(pending, true)).isInstanceOf(PaymentRefusedException.class)
                .hasMessage(PaymentRefusedException.MESSAGE);
    }

    @Test
    void notPossible404DeletesTheBookingAndGives404WithPaymentsDetail() {
        given(api.capture(any(), any())).willReturn(new NotPossible<>(404, "Payment 'x' was not found."));

        assertThatThrownBy(() -> payments.capture(pending, true)).isInstanceOf(PaymentNotFoundException.class)
                .hasMessage("Payment 'x' was not found.");
        verify(writer).deletePending(pending.getId(), TRAVEL);
    }

    @Test
    void notPossible409DeletesTheBookingAndGives409WithPaymentsDetail() {
        given(api.capture(any(), any())).willReturn(new NotPossible<>(409, "This payment is not approved yet."));

        assertThatThrownBy(() -> payments.capture(pending, false)).isInstanceOf(BookingConflictException.class)
                .hasMessage("This payment is not approved yet.");
        verify(writer).deletePending(pending.getId(), TRAVEL);
    }

    @Test
    void noAnswerKeepsTheBookingPendingAndChangesNothing() {
        given(api.capture(any(), any())).willReturn(new NoAnswer<>("timeout"));

        Subscription result = payments.capture(pending, true);

        assertThat(result.result()).isEqualTo(Subscription.Result.PENDING);
        assertThat(result.booking()).isSameAs(pending);
        verifyNoInteractions(writer, bookings);
    }

    // --- refund before a cancel

    @Test
    void bookingWithoutAPaymentIsNotRefunded() {
        payments.refundBeforeCancel(new Booking(TRAVEL, USER));

        verifyNoInteractions(api);
    }

    @Test
    void refundDoneLetsTheCancelGoOn() {
        Booking confirmed = withStatus(Booking.pending(TRAVEL, USER, PAYMENT, PRICE), BookingStatus.CONFIRMED);
        given(api.refund(PAYMENT, confirmed.getId())).willReturn(new Done<>(new Refunded("REFUNDED", PRICE, "EUR")));

        payments.refundBeforeCancel(confirmed);

        verify(api).refund(PAYMENT, confirmed.getId());
    }

    @Test
    void refundClosedLetsTheCancelGoOn() {
        given(api.refund(PAYMENT, pending.getId()))
                .willReturn(new Done<>(new Refunded("CLOSED", BigDecimal.ZERO, "EUR")));

        assertThatCode(() -> payments.refundBeforeCancel(pending)).doesNotThrowAnyException();
        verify(api).refund(PAYMENT, pending.getId());
        // The cancel itself is BookingService's: nothing written or deleted here.
        verifyNoInteractions(writer, bookings);
    }

    @Test
    void refundWithoutAnAnswerGives503() {
        given(api.refund(PAYMENT, pending.getId())).willReturn(new NoAnswer<>("timeout"));

        assertThatThrownBy(() -> payments.refundBeforeCancel(pending)).isInstanceOf(RefundFailedException.class)
                .hasMessage("The refund did not go through. Nothing was cancelled: try again.");
    }

    @Test
    void refundRefusedGives503() {
        given(api.refund(PAYMENT, pending.getId())).willReturn(new Refused<>("?"));

        assertThatThrownBy(() -> payments.refundBeforeCancel(pending)).isInstanceOf(RefundFailedException.class);
    }

    /** Nothing was ever paid for a PENDING booking that payment does not know. */
    @ParameterizedTest
    @ValueSource(ints = {404, 409})
    void refundNotPossibleOnAPendingBookingLetsTheCancelGoOn(int status) {
        given(api.refund(PAYMENT, pending.getId())).willReturn(new NotPossible<>(status, "detail"));

        assertThatCode(() -> payments.refundBeforeCancel(pending)).doesNotThrowAnyException();
        verify(api).refund(PAYMENT, pending.getId());
        verifyNoInteractions(writer, bookings);
    }

    /** Should never happen: 503 and an error in the log. */
    @ParameterizedTest
    @ValueSource(ints = {404, 409})
    void refundNotPossibleOnAConfirmedBookingGives503(int status) {
        Booking confirmed = withStatus(Booking.pending(TRAVEL, USER, PAYMENT, PRICE), BookingStatus.CONFIRMED);
        given(api.refund(PAYMENT, confirmed.getId())).willReturn(new NotPossible<>(status, "detail"));

        assertThatThrownBy(() -> payments.refundBeforeCancel(confirmed)).isInstanceOf(RefundFailedException.class);
    }

    private void captureDone(String paidWith) {
        given(api.capture(any(), any())).willReturn(new Done<>(new Captured("CAPTURED", PRICE, "EUR", paidWith)));
    }

    private static Booking withStatus(Booking booking, BookingStatus status) {
        ReflectionTestUtils.setField(booking, "status", status);
        return booking;
    }
}
