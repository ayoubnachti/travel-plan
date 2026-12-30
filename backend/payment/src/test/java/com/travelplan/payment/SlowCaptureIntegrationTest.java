package com.travelplan.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.payment.payment.InternalPaymentDtos.CaptureRequest;
import com.travelplan.payment.payment.InternalPaymentDtos.CaptureResponse;
import com.travelplan.payment.payment.PayMethod;
import com.travelplan.payment.payment.Payment;
import com.travelplan.payment.payment.PaymentMethodRepository;
import com.travelplan.payment.payment.PaymentProvider;
import com.travelplan.payment.payment.PaymentRepository;
import com.travelplan.payment.payment.PaymentStatus;
import com.travelplan.payment.paypal.SlowPayPal;
import com.travelplan.payment.paypal.SlowPayPal.Call;
import com.travelplan.payment.service.SettlementService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The real PayPal client and its timeouts, a fake PayPal over HTTP that answers
 * the capture after 4 s, and a real PostgreSQL: booking would have stopped
 * waiting, but payment still saves the capture, so the next identical request
 * is answered from the row.
 */
@SpringBootTest(properties = {"spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore",
        "eureka.client.register-with-eureka=false", "eureka.client.fetch-registry=false",
        "travelplan.paypal.client-id=test-client-id", "travelplan.paypal.client-secret=dev-only-paypal-secret"})
@Testcontainers
class SlowCaptureIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("payment_test").withUsername("payment_test").withPassword("payment_test");

    private static final SlowPayPal PAYPAL = startPayPal();

    private static final UUID USER = UUID.fromString("7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e");
    private static final UUID TRAVEL = UUID.fromString("3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10");
    private static final BigDecimal AMOUNT = new BigDecimal("499.00");

    @Autowired
    private SettlementService service;

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private PaymentMethodRepository methods;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void paypal(DynamicPropertyRegistry registry) {
        registry.add("travelplan.paypal.base-url", PAYPAL::baseUrl);
    }

    @AfterAll
    static void stopPayPal() {
        PAYPAL.close();
    }

    @Test
    void aCaptureThatAnswersAfter4SecondsIsSavedAsCaptured() {
        UUID paymentId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID methodId = methods.findByProvider(PaymentProvider.PAYPAL).orElseThrow().getId();
        payments.saveAndFlush(new Payment(paymentId, USER, TRAVEL, methodId, PayMethod.CARD, AMOUNT, "EUR", "ORDER-1",
                Instant.now().truncatedTo(ChronoUnit.MICROS)));
        PAYPAL.delay(Call.CAPTURE, Duration.ofSeconds(4));
        CaptureRequest request = new CaptureRequest(bookingId, USER, TRAVEL, AMOUNT);

        CaptureResponse first = service.capture(paymentId, request);

        assertThat(first).isEqualTo(new CaptureResponse(PaymentStatus.CAPTURED, AMOUNT, "EUR", PayMethod.CARD));
        assertThat(
                jdbc.queryForMap("SELECT status, booking_id, paypal_capture_id FROM payments WHERE id = ?", paymentId))
                .containsEntry("status", "CAPTURED").containsEntry("booking_id", bookingId)
                .containsEntry("paypal_capture_id", SlowPayPal.CAPTURE_ID);

        // booking's next identical request: answered from the row, at once.
        long start = System.nanoTime();
        CaptureResponse again = service.capture(paymentId, request);
        assertThat(again).isEqualTo(first);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
    }

    private static SlowPayPal startPayPal() {
        try {
            return new SlowPayPal();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
