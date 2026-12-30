package com.travelplan.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.travelplan.payment.payment.InternalPaymentDtos.CaptureRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.CaptureResponse;
import com.travelplan.payment.payment.InternalPaymentDtos.RefundRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.RefundResponse;
import com.travelplan.payment.payment.PayMethod;
import com.travelplan.payment.payment.Payment;
import com.travelplan.payment.payment.PaymentMethodRepository;
import com.travelplan.payment.payment.PaymentProvider;
import com.travelplan.payment.payment.PaymentRepository;
import com.travelplan.payment.payment.PaymentStatus;
import com.travelplan.payment.paypal.PayPalAnswer;
import com.travelplan.payment.paypal.PayPalClient;
import com.travelplan.payment.paypal.PayPalOrder;
import com.travelplan.payment.paypal.PayPalRefund;
import com.travelplan.payment.paypal.PayPalUnavailableException;
import com.travelplan.payment.service.PaymentConflictException;
import com.travelplan.payment.service.PaymentRefusedException;
import com.travelplan.payment.service.PaymentUnavailableException;
import com.travelplan.payment.service.SettlementService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Capture and refund against a real PostgreSQL, PayPal mocked: what is saved
 * after a 402 or a 409, requests sent twice, two requests at the same time
 * ({@code FOR UPDATE NOWAIT}), and the booking id constraint.
 */
@SpringBootTest(properties = {"spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "travelplan.paypal.client-id=test-client-id", "travelplan.paypal.client-secret=dev-only-paypal-secret"})
@Testcontainers
class SettlementIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("payment_test").withUsername("payment_test").withPassword("payment_test");

    private static final UUID USER = UUID.fromString("7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e");
    private static final UUID TRAVEL = UUID.fromString("3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10");
    private static final BigDecimal AMOUNT = new BigDecimal("499.00");
    private static final String CAPTURE_ID = "3C679366HH908993F";

    @Autowired
    private SettlementService service;

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private PaymentMethodRepository methods;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private PayPalClient paypal;

    private UUID paymentId;
    private String orderId;
    private UUID bookingId;

    @BeforeEach
    void newPayment() {
        jdbc.update("DELETE FROM payments");
        paymentId = UUID.randomUUID();
        orderId = "ORDER-" + paymentId;
        bookingId = UUID.randomUUID();
        save(paymentId, orderId);
    }

    @Test
    void refusedIsStillSavedAfterThe402() {
        given(paypal.captureOrder(any(), any()))
                .willReturn(new PayPalAnswer.HttpError<>(422, "INSTRUMENT_DECLINED", "dbg"));

        assertThatThrownBy(() -> service.capture(paymentId, capture())).isInstanceOf(PaymentRefusedException.class);

        assertThat(row()).containsEntry("status", "REFUSED").containsEntry("booking_id", bookingId);
    }

    @Test
    void bookingIdIsNullAfterNotApproved() {
        given(paypal.captureOrder(any(), any()))
                .willReturn(new PayPalAnswer.HttpError<>(422, "ORDER_NOT_APPROVED", "dbg"));

        assertThatThrownBy(() -> service.capture(paymentId, capture())).isInstanceOf(PaymentConflictException.class);

        assertThat(row()).containsEntry("status", "CREATED");
        assertThat(row().get("booking_id")).isNull();
    }

    @Test
    void captureSentTwiceCapturesOnceWithTheSameAnswer() {
        given(paypal.captureOrder(any(), any())).willReturn(captured());

        CaptureResponse first = service.capture(paymentId, capture());
        CaptureResponse second = service.capture(paymentId, capture());

        assertThat(first).isEqualTo(new CaptureResponse(PaymentStatus.CAPTURED, AMOUNT, "EUR", PayMethod.CARD));
        assertThat(second).isEqualTo(first);
        verify(paypal, times(1)).captureOrder(orderId, paymentId + "-" + bookingId);
        verify(paypal, never()).getOrder(any());
        assertThat(row()).containsEntry("status", "CAPTURED").containsEntry("paypal_capture_id", CAPTURE_ID)
                .containsEntry("paid_with", "CARD").containsEntry("booking_id", bookingId);
    }

    /**
     * The first request holds the row lock while it waits for PayPal. The second
     * gets 503 at once (NOWAIT), and PayPal sees one capture.
     */
    @Test
    void twoCapturesAtTheSameTimeOneWinsTheOtherGets503() throws Exception {
        CountDownLatch inPayPal = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        given(paypal.captureOrder(any(), any())).willAnswer(invocation -> {
            inPayPal.countDown();
            release.await(10, TimeUnit.SECONDS);
            return captured();
        });

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<CaptureResponse> first = executor.submit(() -> service.capture(paymentId, capture()));
            assertThat(inPayPal.await(10, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            assertThatThrownBy(() -> service.capture(paymentId, capture()))
                    .isInstanceOf(PaymentUnavailableException.class).hasMessage(PaymentUnavailableException.BUSY);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));

            release.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS).status()).isEqualTo(PaymentStatus.CAPTURED);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        verify(paypal, times(1)).captureOrder(any(), any());
        assertThat(row()).containsEntry("status", "CAPTURED");
    }

    @Test
    void timeoutThenARetryThatFindsTheCaptureCapturesOnce() {
        given(paypal.captureOrder(any(), any())).willReturn(new PayPalAnswer.NoAnswer<>());
        assertThatThrownBy(() -> service.capture(paymentId, capture())).isInstanceOf(PayPalUnavailableException.class);
        assertThat(row()).containsEntry("status", "CREATED").containsEntry("booking_id", bookingId);

        given(paypal.getOrder(orderId)).willReturn(captured());
        CaptureResponse retry = service.capture(paymentId, capture());

        assertThat(retry.status()).isEqualTo(PaymentStatus.CAPTURED);
        verify(paypal, times(1)).captureOrder(any(), any());
        assertThat(row()).containsEntry("status", "CAPTURED").containsEntry("paypal_capture_id", CAPTURE_ID);
    }

    @Test
    void refundSentTwiceRefundsOnce() {
        given(paypal.captureOrder(any(), any())).willReturn(captured());
        given(paypal.refundCapture(CAPTURE_ID, paymentId + "-refund"))
                .willReturn(new PayPalAnswer.Ok<>(new PayPalRefund("REFUND-1", "COMPLETED")));
        service.capture(paymentId, capture());

        RefundResponse first = service.refund(paymentId, new RefundRequest(bookingId));
        RefundResponse second = service.refund(paymentId, new RefundRequest(bookingId));

        assertThat(first).isEqualTo(new RefundResponse(PaymentStatus.REFUNDED, AMOUNT, "EUR"));
        assertThat(second).isEqualTo(first);
        verify(paypal, times(1)).refundCapture(any(), any());
        assertThat(row()).containsEntry("status", "REFUNDED");
    }

    @Test
    void refundOfACreatedPaymentClosesItAndALaterCaptureIs409() {
        given(paypal.getOrder(orderId))
                .willReturn(new PayPalAnswer.Ok<>(new PayPalOrder(orderId, "PAYER_ACTION_REQUIRED", null, null)));

        RefundResponse refund = service.refund(paymentId, new RefundRequest(bookingId));

        assertThat(refund.status()).isEqualTo(PaymentStatus.CLOSED);
        assertThat(refund.amount()).isEqualByComparingTo("0");
        assertThat(row()).containsEntry("status", "CLOSED").containsEntry("booking_id", bookingId);
        assertThatThrownBy(() -> service.capture(paymentId, capture())).isInstanceOf(PaymentConflictException.class);
        verify(paypal, never()).captureOrder(any(), any());
    }

    @Test
    void refundOfACapturedPaymentFoundOnlyNowKeepsCapturedWhenTheRefundFails() {
        given(paypal.getOrder(orderId)).willReturn(captured());
        given(paypal.refundCapture(any(), any())).willReturn(new PayPalAnswer.NoAnswer<>());

        assertThatThrownBy(() -> service.refund(paymentId, new RefundRequest(bookingId)))
                .isInstanceOf(PayPalUnavailableException.class);

        assertThat(row()).containsEntry("status", "CAPTURED").containsEntry("paypal_capture_id", CAPTURE_ID)
                .containsEntry("booking_id", bookingId);
    }

    /**
     * {@code UNIQUE (booking_id)}: the flush fails before PayPal is called, and the
     * 409 comes from outside the rolled-back transaction.
     */
    @Test
    void sameBookingIdOnTwoPaymentsGives409OnTheSecondWithoutPayPal() {
        given(paypal.captureOrder(any(), any())).willReturn(captured());
        service.capture(paymentId, capture());
        UUID secondId = UUID.randomUUID();
        String secondOrder = "ORDER-" + secondId;
        save(secondId, secondOrder);

        assertThatThrownBy(() -> service.capture(secondId, capture())).isInstanceOf(PaymentConflictException.class)
                .hasMessage("This payment is already used by another booking.");

        verify(paypal, never()).captureOrder(eq(secondOrder), any());
        verify(paypal, never()).getOrder(any());
        Map<String, Object> second = jdbc.queryForMap("SELECT status, booking_id FROM payments WHERE id = ?", secondId);
        assertThat(second).containsEntry("status", "CREATED");
        assertThat(second.get("booking_id")).isNull();
    }

    private CaptureRequest capture() {
        return new CaptureRequest(bookingId, USER, TRAVEL, new BigDecimal("499"));
    }

    private static PayPalAnswer<PayPalOrder> captured() {
        return new PayPalAnswer.Ok<>(new PayPalOrder("ORDER", "COMPLETED",
                new PayPalOrder.Capture(CAPTURE_ID, "COMPLETED"), PayMethod.CARD));
    }

    private void save(UUID id, String order) {
        UUID methodId = methods.findByProvider(PaymentProvider.PAYPAL).orElseThrow().getId();
        payments.saveAndFlush(new Payment(id, USER, TRAVEL, methodId, PayMethod.PAYPAL, AMOUNT, "EUR", order,
                Instant.now().truncatedTo(ChronoUnit.MICROS)));
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT status, booking_id, paypal_capture_id, paid_with FROM payments WHERE id = ?",
                paymentId);
    }
}
