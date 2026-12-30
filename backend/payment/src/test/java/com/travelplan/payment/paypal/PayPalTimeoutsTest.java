package com.travelplan.payment.paypal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.travelplan.payment.payment.PayMethod;
import com.travelplan.payment.paypal.SlowPayPal.Call;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The read timeouts as PayPalConfig builds them, against a fake PayPal over
 * real HTTP that answers after 4 s: longer than booking waits and than 3 s,
 * shorter than 10 s. Capture and refund still get the answer; the other calls
 * give up after 3 s.
 */
class PayPalTimeoutsTest {

    private static final Duration LATE = Duration.ofSeconds(4);

    private SlowPayPal slowPayPal;
    private PayPalClient paypal;

    @BeforeEach
    void setUp() throws IOException {
        slowPayPal = new SlowPayPal();
        PayPalProperties settings = new PayPalProperties("test-client-id", "dev-only-paypal-secret",
                slowPayPal.baseUrl(), "https://travel.test/my-trips");
        paypal = new PayPalClient(PayPalConfig.payPalRestClientBuilder(), settings, Clock.systemUTC());
    }

    @AfterEach
    void tearDown() {
        slowPayPal.close();
    }

    @Test
    void aCaptureThatAnswersAfter4SecondsIsStillRead() {
        slowPayPal.delay(Call.CAPTURE, LATE);

        PayPalAnswer<PayPalOrder> answer = paypal.captureOrder("ORDER-1", "request-1");

        assertThat(answer).isEqualTo(new PayPalAnswer.Ok<>(new PayPalOrder("ORDER-1", "COMPLETED",
                new PayPalOrder.Capture(SlowPayPal.CAPTURE_ID, "COMPLETED"), PayMethod.CARD)));
    }

    @Test
    void aRefundThatAnswersAfter4SecondsIsStillRead() {
        slowPayPal.delay(Call.REFUND, LATE);

        PayPalAnswer<PayPalRefund> answer = paypal.refundCapture(SlowPayPal.CAPTURE_ID, "request-1");

        assertThat(answer).isEqualTo(new PayPalAnswer.Ok<>(new PayPalRefund("1JU08902781691411", "COMPLETED")));
    }

    @Test
    void readingTheOrderStillGivesUpAfter3Seconds() {
        slowPayPal.delay(Call.READ_ORDER, LATE);

        long start = System.nanoTime();
        PayPalAnswer<PayPalOrder> answer = paypal.getOrder("ORDER-1");

        assertThat(answer).isEqualTo(new PayPalAnswer.NoAnswer<>());
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LATE);
    }

    @Test
    void creatingAnOrderStillGivesUpAfter3Seconds() {
        slowPayPal.delay(Call.CREATE_ORDER, LATE);

        assertThatThrownBy(() -> paypal.createOrder(UUID.randomUUID(), PayMethod.CARD, new BigDecimal("499.00"), "EUR"))
                .isInstanceOf(PayPalUnavailableException.class);
    }

    @Test
    void theTokenStillGivesUpAfter3Seconds() {
        slowPayPal.delay(Call.TOKEN, LATE);

        assertThat(paypal.getOrder("ORDER-1")).isEqualTo(new PayPalAnswer.NoAnswer<>());
    }
}
