package com.travelplan.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.travelplan.payment.payment.InternalPaymentDtos.CaptureRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.CaptureResponse;
import com.travelplan.payment.payment.InternalPaymentDtos.RefundRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.RefundResponse;
import com.travelplan.payment.payment.PayMethod;
import com.travelplan.payment.payment.Payment;
import com.travelplan.payment.payment.PaymentRepository;
import com.travelplan.payment.payment.PaymentStatus;
import com.travelplan.payment.paypal.PayPalAnswer;
import com.travelplan.payment.paypal.PayPalClient;
import com.travelplan.payment.paypal.PayPalOrder;
import com.travelplan.payment.paypal.PayPalRefund;
import com.travelplan.payment.paypal.PayPalUnavailableException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Every check and its order, every row of the capture and refund tables, and
 * which PayPal calls happen. No transaction (the database tests are in
 * SettlementIntegrationTest).
 */
class SettlementServiceTest {

    private static final Instant CREATED_AT = Instant.parse("2027-01-01T10:00:00Z");
    private static final Instant NOW = Instant.parse("2027-01-02T10:00:00Z");
    private static final UUID PAYMENT = UUID.fromString("5e4d3c2b-1a09-4876-9543-210fedcba987");
    private static final UUID USER = UUID.fromString("7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e");
    private static final UUID TRAVEL = UUID.fromString("3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10");
    private static final UUID BOOKING = UUID.fromString("9d2f6c1a-5b7e-4c3d-9e8f-102938475665");
    private static final UUID OTHER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String ORDER = "5O190127TN364715T";
    private static final String CAPTURE_ID = "3C679366HH908993F";
    private static final BigDecimal AMOUNT = new BigDecimal("499.00");
    private static final CaptureRequest CAPTURE = new CaptureRequest(BOOKING, USER, TRAVEL, new BigDecimal("499"));
    private static final RefundRequest REFUND = new RefundRequest(BOOKING);

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final PayPalClient paypal = mock(PayPalClient.class);
    private final SettlementService service = new SettlementService(payments, paypal,
            TransactionOperations.withoutTransaction(), Clock.fixed(NOW, ZoneOffset.UTC));

    private Payment payment;

    @BeforeEach
    void newPayment() {
        payment = new Payment(PAYMENT, USER, TRAVEL, UUID.randomUUID(), PayMethod.PAYPAL, AMOUNT, "EUR", ORDER,
                CREATED_AT);
        given(payments.findForUpdate(PAYMENT)).willReturn(Optional.of(payment));
    }

    // ------------------------------------------------------------------ checks

    @Test
    void unknownPaymentIs404() {
        given(payments.findForUpdate(PAYMENT)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.capture(PAYMENT, CAPTURE)).isInstanceOf(PaymentNotFoundException.class);
        assertThatThrownBy(() -> service.refund(PAYMENT, REFUND)).isInstanceOf(PaymentNotFoundException.class);
        verifyNoInteractions(paypal);
    }

    @Test
    void anotherUsersPaymentIs404EvenWithAnotherTravel() {
        CaptureRequest request = new CaptureRequest(BOOKING, OTHER, OTHER, AMOUNT);

        assertThatThrownBy(() -> service.capture(PAYMENT, request)).isInstanceOf(PaymentNotFoundException.class);
        verifyNoInteractions(paypal);
    }

    @Test
    void anotherTravelIs409BeforeAnotherBooking() {
        payment.attachBooking(OTHER, NOW);

        assertConflict(new CaptureRequest(BOOKING, USER, OTHER, AMOUNT), SettlementService.OTHER_TRAVEL_OR_AMOUNT);
    }

    @Test
    void anotherAmountIs409() {
        assertConflict(new CaptureRequest(BOOKING, USER, TRAVEL, new BigDecimal("499.01")),
                SettlementService.OTHER_TRAVEL_OR_AMOUNT);
    }

    @Test
    void anotherBookingIs409BeforeTheStatus() {
        payment.attachBooking(OTHER, NOW);
        payment.markRefused(NOW);

        assertConflict(CAPTURE, SettlementService.OTHER_BOOKING);
    }

    @Test
    void amount499Equals499Point00() {
        given(paypal.captureOrder(any(), any())).willReturn(order("COMPLETED"));

        assertThat(service.capture(PAYMENT, CAPTURE).status()).isEqualTo(PaymentStatus.CAPTURED);
    }

    // ------------------------------------------------- statuses that answer from
    // the row

    @Test
    void capturedAnswers200FromTheRowWithoutPayPal() {
        payment.attachBooking(BOOKING, NOW);
        payment.markCaptured(CAPTURE_ID, PayMethod.CARD, NOW);

        assertThat(service.capture(PAYMENT, CAPTURE))
                .isEqualTo(new CaptureResponse(PaymentStatus.CAPTURED, AMOUNT, "EUR", PayMethod.CARD));
        verifyNoInteractions(paypal);
    }

    @Test
    void refusedAnswers402WithoutPayPal() {
        payment.attachBooking(BOOKING, NOW);
        payment.markRefused(NOW);

        assertThatThrownBy(() -> service.capture(PAYMENT, CAPTURE)).isInstanceOf(PaymentRefusedException.class)
                .hasMessage(PaymentRefusedException.MESSAGE);
        verifyNoInteractions(paypal);
    }

    @Test
    void refundedOrClosedAnswers409WithoutPayPal() {
        payment.markClosed(BOOKING, NOW);
        assertConflict(CAPTURE, SettlementService.FINISHED);

        payment.markRefunded(CAPTURE_ID, NOW);
        assertConflict(CAPTURE, SettlementService.FINISHED);
        verifyNoInteractions(paypal);
    }

    // ------------------------------------------------------------- first try

    @Test
    void firstTrySavesTheBookingThenCapturesWithItsRequestId() {
        given(paypal.captureOrder(any(), any())).willReturn(order("COMPLETED"));

        CaptureResponse response = service.capture(PAYMENT, CAPTURE);

        InOrder order = inOrder(payments, paypal);
        order.verify(payments).saveAndFlush(payment);
        order.verify(paypal).captureOrder(ORDER, PAYMENT + "-" + BOOKING);
        verify(paypal, never()).getOrder(any());
        assertThat(response)
                .isEqualTo(new CaptureResponse(PaymentStatus.CAPTURED, AMOUNT, "EUR", PayMethod.CARD));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(payment.getPaypalCaptureId()).isEqualTo(CAPTURE_ID);
        assertThat(payment.getPaidWith()).isEqualTo(PayMethod.CARD);
        assertThat(payment.getBookingId()).isEqualTo(BOOKING);
        assertThat(payment.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void bookingIdOnAnotherPaymentIs409WithoutPayPal() {
        given(payments.saveAndFlush(payment)).willThrow(new DataIntegrityViolationException("payments_booking_id_key"));

        assertConflict(CAPTURE, SettlementService.OTHER_BOOKING);
        verifyNoInteractions(paypal);
    }

    @Test
    void lockedRowIs503Busy() {
        given(payments.findForUpdate(PAYMENT)).willThrow(new CannotAcquireLockException("NOWAIT"));

        assertThatThrownBy(() -> service.capture(PAYMENT, CAPTURE)).isInstanceOf(PaymentUnavailableException.class)
                .hasMessage(PaymentUnavailableException.BUSY);
        assertThatThrownBy(() -> service.refund(PAYMENT, REFUND)).isInstanceOf(PaymentUnavailableException.class)
                .hasMessage(PaymentUnavailableException.BUSY);
        verifyNoInteractions(paypal);
    }

    // ------------------------------------------------------------- capture table

    @Test
    void paidWithFallsBackToThePaymentsMethod() {
        given(paypal.captureOrder(any(), any())).willReturn(new PayPalAnswer.Ok<>(
                new PayPalOrder(ORDER, "COMPLETED", new PayPalOrder.Capture(CAPTURE_ID, "COMPLETED"), null)));

        assertThat(service.capture(PAYMENT, CAPTURE).paidWith()).isEqualTo(PayMethod.PAYPAL);
    }

    @ParameterizedTest
    @ValueSource(strings = { "DECLINED", "FAILED" })
    void declinedOrFailedCaptureIsRefused(String status) {
        given(paypal.captureOrder(any(), any())).willReturn(order(status));

        assertRefused(() -> service.capture(PAYMENT, CAPTURE));
    }

    /** The order says COMPLETED, its capture says DECLINED: refused. */
    @Test
    void completedOrderWithADeclinedCaptureIsRefused() {
        given(paypal.captureOrder(any(), any())).willReturn(new PayPalAnswer.Ok<>(
                new PayPalOrder(ORDER, "COMPLETED", new PayPalOrder.Capture(CAPTURE_ID, "DECLINED"), PayMethod.CARD)));

        assertRefused(() -> service.capture(PAYMENT, CAPTURE));
    }

    @Test
    void pendingCaptureIs503AndKeepsTheBooking() {
        given(paypal.captureOrder(any(), any())).willReturn(order("PENDING"));

        assertStillCreated(PaymentUnavailableException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = { "REFUNDED", "PARTIALLY_REFUNDED" })
    void refundedCaptureIs409AndSavesRefunded(String status) {
        given(paypal.captureOrder(any(), any())).willReturn(order(status));

        assertConflict(CAPTURE, SettlementService.FINISHED);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(payment.getPaypalCaptureId()).isEqualTo(CAPTURE_ID);
    }

    @Test
    void unknownCaptureStatusIs503() {
        given(paypal.captureOrder(any(), any())).willReturn(order("SOMETHING_NEW"));

        assertStillCreated(PaymentUnavailableException.class);
    }

    @Test
    void completedCaptureWithoutAnIdIs503() {
        given(paypal.captureOrder(any(), any())).willReturn(new PayPalAnswer.Ok<>(
                new PayPalOrder(ORDER, "COMPLETED", new PayPalOrder.Capture(null, "COMPLETED"), null)));

        assertStillCreated(PaymentUnavailableException.class);
    }

    @Test
    void answerWithoutACaptureIs503() {
        given(paypal.captureOrder(any(), any()))
                .willReturn(new PayPalAnswer.Ok<>(new PayPalOrder(ORDER, "COMPLETED", null, null)));

        assertStillCreated(PaymentUnavailableException.class);
    }

    // -------------------------------------------------------------- error table

    @Test
    void alreadyCapturedReadsTheOrderThenUsesTheCaptureTable() {
        given(paypal.captureOrder(any(), any())).willReturn(error(422, "ORDER_ALREADY_CAPTURED"));
        given(paypal.getOrder(ORDER)).willReturn(order("COMPLETED"));

        assertThat(service.capture(PAYMENT, CAPTURE).status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(payment.getPaypalCaptureId()).isEqualTo(CAPTURE_ID);
    }

    @ParameterizedTest
    @ValueSource(ints = { 400, 401, 403, 429, 500, 503 })
    void alreadyCapturedThenReadFailureIs503(int status) {
        given(paypal.captureOrder(any(), any())).willReturn(error(422, "ORDER_ALREADY_CAPTURED"));
        given(paypal.getOrder(ORDER)).willReturn(error(status, null));

        assertStillCreated(PayPalUnavailableException.class);
    }

    @Test
    void alreadyCapturedThenReadTimeoutIs503() {
        given(paypal.captureOrder(any(), any())).willReturn(error(422, "ORDER_ALREADY_CAPTURED"));
        given(paypal.getOrder(ORDER)).willReturn(new PayPalAnswer.NoAnswer<>());

        assertStillCreated(PayPalUnavailableException.class);
    }

    @Test
    void alreadyCapturedThenRead404IsRefused() {
        given(paypal.captureOrder(any(), any())).willReturn(error(422, "ORDER_ALREADY_CAPTURED"));
        given(paypal.getOrder(ORDER)).willReturn(error(404, null));

        assertRefused(() -> service.capture(PAYMENT, CAPTURE));
    }

    @ParameterizedTest
    @ValueSource(strings = { "ORDER_NOT_APPROVED", "PAYER_ACTION_REQUIRED" })
    void notApprovedIs409AndFreesTheBooking(String issue) {
        given(paypal.captureOrder(any(), any())).willReturn(error(422, issue));

        assertConflict(CAPTURE, SettlementService.NOT_APPROVED);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CREATED);
        assertThat(payment.getBookingId()).isNull();
    }

    @Test
    void completionInProgressIs503AndKeepsTheBooking() {
        given(paypal.captureOrder(any(), any())).willReturn(error(422, "ORDER_COMPLETION_IN_PROGRESS"));

        assertStillCreated(PaymentUnavailableException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = { "INSTRUMENT_DECLINED", "PAYER_CANNOT_PAY", "TRANSACTION_REFUSED" })
    void another422IsRefused(String issue) {
        given(paypal.captureOrder(any(), any())).willReturn(error(422, issue));

        assertRefused(() -> service.capture(PAYMENT, CAPTURE));
    }

    @Test
    void a422WithoutAnIssueIsRefused() {
        given(paypal.captureOrder(any(), any())).willReturn(error(422, null));

        assertRefused(() -> service.capture(PAYMENT, CAPTURE));
    }

    @Test
    void expiredOrderIsRefused() {
        given(paypal.captureOrder(any(), any())).willReturn(error(404, "RESOURCE_NOT_FOUND"));

        assertRefused(() -> service.capture(PAYMENT, CAPTURE));
    }

    @ParameterizedTest
    @ValueSource(ints = { 400, 401, 403, 429, 500, 502, 503 })
    void otherErrorsAre503AndKeepTheBooking(int status) {
        given(paypal.captureOrder(any(), any())).willReturn(error(status, null));

        assertStillCreated(PayPalUnavailableException.class);
    }

    @Test
    void timeoutIs503AndKeepsTheBooking() {
        given(paypal.captureOrder(any(), any())).willReturn(new PayPalAnswer.NoAnswer<>());

        assertStillCreated(PayPalUnavailableException.class);
    }

    // ------------------------------------------------------------------ retry

    @Test
    void retryReadsTheOrderAndUsesItsCaptureWithoutCapturingAgain() {
        payment.attachBooking(BOOKING, NOW);
        given(paypal.getOrder(ORDER)).willReturn(order("COMPLETED"));

        assertThat(service.capture(PAYMENT, CAPTURE).status()).isEqualTo(PaymentStatus.CAPTURED);
        verify(paypal, never()).captureOrder(any(), any());
        verify(payments, never()).saveAndFlush(any());
    }

    @Test
    void retryOfAPendingCaptureIs503WithoutCapturingAgain() {
        payment.attachBooking(BOOKING, NOW);
        given(paypal.getOrder(ORDER)).willReturn(order("PENDING"));

        assertStillCreated(PaymentUnavailableException.class);
        verify(paypal, never()).captureOrder(any(), any());
    }

    @Test
    void retryOfAVoidedOrderIsRefused() {
        payment.attachBooking(BOOKING, NOW);
        given(paypal.getOrder(ORDER)).willReturn(new PayPalAnswer.Ok<>(new PayPalOrder(ORDER, "VOIDED", null, null)));

        assertRefused(() -> service.capture(PAYMENT, CAPTURE));
        verify(paypal, never()).captureOrder(any(), any());
    }

    @Test
    void retryWithoutACaptureReadsFirstThenCaptures() {
        payment.attachBooking(BOOKING, NOW);
        given(paypal.getOrder(ORDER)).willReturn(new PayPalAnswer.Ok<>(new PayPalOrder(ORDER, "APPROVED", null, null)));
        given(paypal.captureOrder(any(), any())).willReturn(order("COMPLETED"));

        assertThat(service.capture(PAYMENT, CAPTURE).status()).isEqualTo(PaymentStatus.CAPTURED);
        InOrder order = inOrder(paypal);
        order.verify(paypal).getOrder(ORDER);
        order.verify(paypal).captureOrder(ORDER, PAYMENT + "-" + BOOKING);
    }

    @Test
    void retryWhenTheOrderExpiredIsRefused() {
        payment.attachBooking(BOOKING, NOW);
        given(paypal.getOrder(ORDER)).willReturn(error(404, null));

        assertRefused(() -> service.capture(PAYMENT, CAPTURE));
        verify(paypal, never()).captureOrder(any(), any());
    }

    @ParameterizedTest
    @ValueSource(ints = { 400, 401, 403, 429, 500 })
    void retryWhenTheReadFailsIs503WithoutCapturing(int status) {
        payment.attachBooking(BOOKING, NOW);
        given(paypal.getOrder(ORDER)).willReturn(error(status, null));

        assertStillCreated(PayPalUnavailableException.class);
        verify(paypal, never()).captureOrder(any(), any());
    }

    @Test
    void retryWhenTheReadTimesOutIs503WithoutCapturing() {
        payment.attachBooking(BOOKING, NOW);
        given(paypal.getOrder(ORDER)).willReturn(new PayPalAnswer.NoAnswer<>());

        assertStillCreated(PayPalUnavailableException.class);
        verify(paypal, never()).captureOrder(any(), any());
    }

    // ------------------------------------------------------------------ refund

    @Test
    void refundForAnotherBookingIs409() {
        payment.attachBooking(OTHER, NOW);

        assertThatThrownBy(() -> service.refund(PAYMENT, REFUND)).isInstanceOf(PaymentConflictException.class)
                .hasMessage(SettlementService.OTHER_BOOKING);
        verifyNoInteractions(paypal);
    }

    @Test
    void refundedAnswersTheAmountWithoutPayPal() {
        captured();
        payment.markRefunded(null, NOW);

        assertThat(service.refund(PAYMENT, REFUND))
                .isEqualTo(new RefundResponse(PaymentStatus.REFUNDED, AMOUNT, "EUR"));
        verifyNoInteractions(paypal);
    }

    @Test
    void closedOrRefusedAnswersClosedWithZeroAndKeepsTheStatus() {
        payment.markRefused(NOW);
        assertThat(service.refund(PAYMENT, REFUND))
                .isEqualTo(new RefundResponse(PaymentStatus.CLOSED, BigDecimal.ZERO, "EUR"));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUSED);

        payment.markClosed(BOOKING, NOW);
        assertThat(service.refund(PAYMENT, REFUND).status()).isEqualTo(PaymentStatus.CLOSED);
        verifyNoInteractions(paypal);
    }

    @ParameterizedTest
    @ValueSource(strings = { "COMPLETED", "PENDING" })
    void capturedIsRefunded(String refundStatus) {
        captured();
        given(paypal.refundCapture(CAPTURE_ID, PAYMENT + "-refund"))
                .willReturn(new PayPalAnswer.Ok<>(new PayPalRefund("REFUND-1", refundStatus)));

        assertThat(service.refund(PAYMENT, REFUND))
                .isEqualTo(new RefundResponse(PaymentStatus.REFUNDED, AMOUNT, "EUR"));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(payment.getPaypalCaptureId()).isEqualTo(CAPTURE_ID);
    }

    @Test
    void captureAlreadyFullyRefundedIsRefunded() {
        captured();
        given(paypal.refundCapture(any(), any())).willReturn(error(422, "CAPTURE_FULLY_REFUNDED"));

        assertThat(service.refund(PAYMENT, REFUND).status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void failedRefundIs503AndStaysCaptured() {
        captured();
        given(paypal.refundCapture(any(), any()))
                .willReturn(new PayPalAnswer.Ok<>(new PayPalRefund("REFUND-1", "FAILED")))
                .willReturn(error(422, "REFUND_NOT_ALLOWED")).willReturn(error(500, null))
                .willReturn(new PayPalAnswer.NoAnswer<>());

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> service.refund(PAYMENT, REFUND)).isInstanceOf(PayPalUnavailableException.class);
            assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CAPTURED);
        }
    }

    @Test
    void createdWithACompletedCaptureIsSavedCapturedThenRefunded() {
        given(paypal.getOrder(ORDER)).willReturn(order("COMPLETED"));
        given(paypal.refundCapture(CAPTURE_ID, PAYMENT + "-refund"))
                .willReturn(new PayPalAnswer.Ok<>(new PayPalRefund("REFUND-1", "COMPLETED")));

        assertThat(service.refund(PAYMENT, REFUND).status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(payment.getPaypalCaptureId()).isEqualTo(CAPTURE_ID);
        assertThat(payment.getPaidWith()).isEqualTo(PayMethod.CARD);
        assertThat(payment.getBookingId()).isEqualTo(BOOKING);
    }

    @Test
    void createdWithACompletedCaptureKeepsCapturedWhenTheRefundFails() {
        given(paypal.getOrder(ORDER)).willReturn(order("COMPLETED"));
        given(paypal.refundCapture(any(), any())).willReturn(new PayPalAnswer.NoAnswer<>());

        assertThatThrownBy(() -> service.refund(PAYMENT, REFUND)).isInstanceOf(PayPalUnavailableException.class);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(payment.getPaypalCaptureId()).isEqualTo(CAPTURE_ID);
    }

    @ParameterizedTest
    @ValueSource(strings = { "PENDING", "SOMETHING_NEW" })
    void createdWithAPendingOrUnknownCaptureIs503AndNothingChanges(String status) {
        given(paypal.getOrder(ORDER)).willReturn(order(status));

        assertThatThrownBy(() -> service.refund(PAYMENT, REFUND)).isInstanceOf(PaymentUnavailableException.class);
        assertUnchanged();
    }

    @ParameterizedTest
    @ValueSource(ints = { 400, 401, 403, 429, 500 })
    void createdWhenTheReadFailsIs503AndNothingChanges(int status) {
        given(paypal.getOrder(ORDER)).willReturn(error(status, null));

        assertThatThrownBy(() -> service.refund(PAYMENT, REFUND)).isInstanceOf(PayPalUnavailableException.class);
        assertUnchanged();
    }

    @Test
    void createdWhenTheReadTimesOutIs503AndNothingChanges() {
        given(paypal.getOrder(ORDER)).willReturn(new PayPalAnswer.NoAnswer<>());

        assertThatThrownBy(() -> service.refund(PAYMENT, REFUND)).isInstanceOf(PayPalUnavailableException.class);
        assertUnchanged();
    }

    @Test
    void createdWithARefundedCaptureIsRefunded() {
        given(paypal.getOrder(ORDER)).willReturn(order("REFUNDED"));

        assertThat(service.refund(PAYMENT, REFUND))
                .isEqualTo(new RefundResponse(PaymentStatus.REFUNDED, AMOUNT, "EUR"));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        verify(paypal, never()).refundCapture(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = { "DECLINED", "FAILED" })
    void createdWithADeclinedCaptureIsClosed(String status) {
        given(paypal.getOrder(ORDER)).willReturn(order(status));

        assertClosed();
    }

    @Test
    void createdWithoutACaptureIsClosed() {
        given(paypal.getOrder(ORDER)).willReturn(new PayPalAnswer.Ok<>(new PayPalOrder(ORDER, "APPROVED", null, null)));

        assertClosed();
    }

    @Test
    void createdWithAnExpiredOrderIsClosed() {
        given(paypal.getOrder(ORDER)).willReturn(error(404, null));

        assertClosed();
    }

    // ----------------------------------------------------------------- helpers

    private void captured() {
        payment.attachBooking(BOOKING, NOW);
        payment.markCaptured(CAPTURE_ID, PayMethod.PAYPAL, NOW);
    }

    private static PayPalAnswer<PayPalOrder> order(String captureStatus) {
        return new PayPalAnswer.Ok<>(new PayPalOrder(ORDER, "COMPLETED",
                new PayPalOrder.Capture(CAPTURE_ID, captureStatus), PayMethod.CARD));
    }

    private static <T> PayPalAnswer<T> error(int status, String issue) {
        return new PayPalAnswer.HttpError<>(status, issue, "f1d2c3b4a5");
    }

    private void assertConflict(CaptureRequest request, String detail) {
        assertThatThrownBy(() -> service.capture(PAYMENT, request)).isInstanceOf(PaymentConflictException.class)
                .hasMessage(detail);
    }

    private void assertRefused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(PaymentRefusedException.class);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUSED);
    }

    private void assertStillCreated(Class<? extends RuntimeException> expected) {
        assertThatThrownBy(() -> service.capture(PAYMENT, CAPTURE)).isInstanceOf(expected);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CREATED);
        assertThat(payment.getBookingId()).isEqualTo(BOOKING);
        assertThat(payment.getPaypalCaptureId()).isNull();
    }

    private void assertUnchanged() {
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CREATED);
        assertThat(payment.getBookingId()).isNull();
        assertThat(payment.getUpdatedAt()).isEqualTo(CREATED_AT);
    }

    private void assertClosed() {
        assertThat(service.refund(PAYMENT, REFUND))
                .isEqualTo(new RefundResponse(PaymentStatus.CLOSED, BigDecimal.ZERO, "EUR"));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CLOSED);
        assertThat(payment.getBookingId()).isEqualTo(BOOKING);
        verify(paypal, never()).refundCapture(any(), any());
    }
}
