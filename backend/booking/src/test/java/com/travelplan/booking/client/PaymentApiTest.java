package com.travelplan.booking.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.sun.net.httpserver.HttpServer;
import com.travelplan.booking.client.PaymentApi.Answer;
import com.travelplan.booking.client.PaymentApi.CaptureRequest;
import com.travelplan.booking.client.PaymentApi.Captured;
import com.travelplan.booking.client.PaymentApi.Done;
import com.travelplan.booking.client.PaymentApi.NoAnswer;
import com.travelplan.booking.client.PaymentApi.NotPossible;
import com.travelplan.booking.client.PaymentApi.Refunded;
import com.travelplan.booking.client.PaymentApi.Refused;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * PaymentApi exactly as RemoteClientsConfig builds it, against a fake payment
 * service: URL, body and token of both calls, every row of the answer table,
 * and it never throws. The 4 s read timeout runs against a real local HTTP
 * server, because MockRestServiceServer replaces the request factory.
 */
class PaymentApiTest {

    private static final UUID PAYMENT = UUID.fromString("5e4d3c2b-1a09-4876-9543-210fedcba987");
    private static final UUID BOOKING = UUID.fromString("9d2f6c1a-5b7e-4c3d-9e8f-102938475665");
    private static final UUID USER = UUID.fromString("7b0c8a52-6f6e-4f0e-9a53-0f6f4b1c2d3e");
    private static final UUID TRAVEL = UUID.fromString("3f0d1c7e-1a52-4f7b-8a0e-5d2c9b7e6f10");
    private static final String CAPTURE_URL = "http://payment/internal/payments/" + PAYMENT + "/capture";
    private static final String REFUND_URL = "http://payment/internal/payments/" + PAYMENT + "/refund";
    private static final CaptureRequest CAPTURE = new CaptureRequest(BOOKING, USER, TRAVEL, new BigDecimal("499.00"));
    private static final MediaType PROBLEM = MediaType.APPLICATION_PROBLEM_JSON;

    private RestClient.Builder builder;
    private MockRestServiceServer server;
    private PaymentApi payments;

    @BeforeEach
    void setUp() {
        builder = RemoteClientsConfig.paymentBuilder(new RemoteClientsConfig().loadBalancedRestClientBuilder());
        server = MockRestServiceServer.bindTo(builder).build();
        payments = new PaymentApi(builder, "http://payment");
        Jwt jwt = new Jwt("caller-token", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "RS256"),
                Map.of("sub", USER.toString()));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    // --- URL, body and token

    @Test
    void captureSendsTheBodyAndTheTokenAndReadsTheAnswer() {
        server.expect(requestTo(CAPTURE_URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer caller-token"))
                .andExpect(content().json("""
                        {"bookingId":"%s","userId":"%s","travelId":"%s","amount":499.00}""".formatted(BOOKING, USER,
                        TRAVEL), JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {"status":"CAPTURED","amount":499.00,"currency":"EUR","paidWith":"CARD","extra":1}""",
                        MediaType.APPLICATION_JSON));

        Answer<Captured> answer = payments.capture(PAYMENT, CAPTURE);

        assertThat(answer).isEqualTo(new Done<>(new Captured("CAPTURED", new BigDecimal("499.00"), "EUR", "CARD")));
        server.verify();
    }

    @Test
    void refundSendsTheBookingIdAndTheTokenAndReadsRefunded() {
        server.expect(requestTo(REFUND_URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer caller-token"))
                .andExpect(content().json("{\"bookingId\":\"" + BOOKING + "\"}", JsonCompareMode.STRICT))
                .andRespond(withSuccess(
                        "{\"status\":\"REFUNDED\",\"amount\":499.00,\"currency\":\"EUR\"}",
                        MediaType.APPLICATION_JSON));

        assertThat(payments.refund(PAYMENT, BOOKING))
                .isEqualTo(new Done<>(new Refunded("REFUNDED", new BigDecimal("499.00"), "EUR")));
        server.verify();
    }

    @Test
    void refundReadsClosed() {
        server.expect(requestTo(REFUND_URL))
                .andRespond(withSuccess(
                        "{\"status\":\"CLOSED\",\"amount\":0,\"currency\":\"EUR\"}",
                        MediaType.APPLICATION_JSON));

        assertThat(payments.refund(PAYMENT, BOOKING))
                .isEqualTo(new Done<>(new Refunded("CLOSED", BigDecimal.ZERO, "EUR")));
    }

    // --- 402, 404, 409

    @Test
    void status402IsRefusedWithTheDetail() {
        server.expect(requestTo(CAPTURE_URL)).andRespond(withStatus(HttpStatus.PAYMENT_REQUIRED).contentType(PROBLEM)
                .body(problem(402, "The payment was refused. Start again with a new payment.")));

        assertThat(payments.capture(PAYMENT, CAPTURE))
                .isEqualTo(new Refused<>("The payment was refused. Start again with a new payment."));
    }

    @Test
    void status402WithoutABodyIsStillRefused() {
        server.expect(requestTo(CAPTURE_URL)).andRespond(withStatus(HttpStatus.PAYMENT_REQUIRED));

        assertThat(payments.capture(PAYMENT, CAPTURE)).isEqualTo(new Refused<>(null));
    }

    @Test
    void status404WithADetailIsNotPossible() {
        server.expect(requestTo(CAPTURE_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(PROBLEM)
                .body(problem(404, "Payment '" + PAYMENT + "' was not found.")));

        assertThat(payments.capture(PAYMENT, CAPTURE))
                .isEqualTo(new NotPossible<>(404, "Payment '" + PAYMENT + "' was not found."));
    }

    @Test
    void status409WithADetailIsNotPossible() {
        server.expect(requestTo(REFUND_URL)).andRespond(withStatus(HttpStatus.CONFLICT).contentType(PROBLEM)
                .body(problem(409, "This payment is already used by another booking.")));

        assertThat(payments.refund(PAYMENT, BOOKING))
                .isEqualTo(new NotPossible<>(409, "This payment is already used by another booking."));
    }

    // --- no answer: a bare 404 or 409 is not from payment

    @Test
    void status404WithoutABodyIsNoAnswer() {
        server.expect(requestTo(CAPTURE_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(payments.capture(PAYMENT, CAPTURE)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void status409WithAnHtmlBodyIsNoAnswer() {
        server.expect(requestTo(CAPTURE_URL)).andRespond(withStatus(HttpStatus.CONFLICT)
                .contentType(MediaType.TEXT_HTML).body("<html><body>409 Conflict</body></html>"));

        assertThat(payments.capture(PAYMENT, CAPTURE)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void status404WithAProblemDetailButNoDetailIsNoAnswer() {
        server.expect(requestTo(REFUND_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(PROBLEM)
                .body("{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404}"));

        assertThat(payments.refund(PAYMENT, BOOKING)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void status409WithBrokenJsonIsNoAnswer() {
        server.expect(requestTo(REFUND_URL))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(PROBLEM).body("{\"detail\":"));

        assertThat(payments.refund(PAYMENT, BOOKING)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void status503IsNoAnswer() {
        server.expect(requestTo(CAPTURE_URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).contentType(PROBLEM)
                .body(problem(503, "PayPal did not answer.")));

        assertThat(payments.capture(PAYMENT, CAPTURE)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void status500IsNoAnswer() {
        server.expect(requestTo(REFUND_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(payments.refund(PAYMENT, BOOKING)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void status200WithAnUnreadableBodyIsNoAnswer() {
        server.expect(requestTo(CAPTURE_URL)).andRespond(withSuccess("<html>ok</html>", MediaType.TEXT_HTML));

        assertThat(payments.capture(PAYMENT, CAPTURE)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void status200WithMissingFieldsIsNoAnswer() {
        server.expect(requestTo(CAPTURE_URL))
                .andRespond(withSuccess("{\"status\":\"CAPTURED\",\"amount\":499.00}", MediaType.APPLICATION_JSON));

        assertThat(payments.capture(PAYMENT, CAPTURE)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void status200WithAnUnknownRefundStatusIsNoAnswer() {
        server.expect(requestTo(REFUND_URL))
                .andRespond(withSuccess("{\"status\":\"PENDING\",\"amount\":499.00}", MediaType.APPLICATION_JSON));

        assertThat(payments.refund(PAYMENT, BOOKING)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void status200WithAnEmptyBodyIsNoAnswer() {
        server.expect(requestTo(REFUND_URL)).andRespond(withStatus(HttpStatus.OK));

        assertThat(payments.refund(PAYMENT, BOOKING)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void connectionRefusedIsNoAnswer() {
        server.expect(requestTo(CAPTURE_URL)).andRespond(withException(new ConnectException("Connection refused")));

        assertThat(payments.capture(PAYMENT, CAPTURE)).isInstanceOf(NoAnswer.class);
    }

    @Test
    void timeoutIsNoAnswer() {
        server.expect(requestTo(REFUND_URL)).andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThat(payments.refund(PAYMENT, BOOKING)).isInstanceOf(NoAnswer.class);
    }

    /**
     * The load balancer throws IllegalStateException when Eureka has no live
     * replica. It runs after the token interceptor, as in the real builder.
     */
    @Test
    void noLiveReplicaIsNoAnswer() {
        RestClient.Builder noReplica = RemoteClientsConfig
                .paymentBuilder(new RemoteClientsConfig().loadBalancedRestClientBuilder())
                .requestInterceptor((request, body, execution) -> {
                    throw new IllegalStateException("No instances available for payment");
                });
        PaymentApi api = new PaymentApi(noReplica, "http://payment");

        assertThat(api.capture(PAYMENT, CAPTURE)).isInstanceOf(NoAnswer.class);
        assertThat(api.refund(PAYMENT, BOOKING)).isInstanceOf(NoAnswer.class);
    }

    /** Never throws, whatever goes wrong during the call. */
    @Test
    void anyOtherExceptionIsNoAnswer() {
        RestClient.Builder broken = RemoteClientsConfig
                .paymentBuilder(new RemoteClientsConfig().loadBalancedRestClientBuilder())
                .requestInterceptor((request, body, execution) -> {
                    throw new IllegalArgumentException("something unexpected");
                });
        PaymentApi api = new PaymentApi(broken, "http://payment");

        assertThat(api.capture(PAYMENT, CAPTURE)).isInstanceOf(NoAnswer.class);
    }

    // --- timeouts

    /**
     * A real server that answers after 3 s: travel's client (2 s read) gives up,
     * payment's (4 s read) gets the answer. The builders come from the same
     * load-balanced builder, as in RemoteClientsConfig.
     */
    @Test
    void theFourSecondReadTimeoutAppliesToPaymentOnly() throws IOException {
        HttpServer slow = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        slow.setExecutor(Executors.newCachedThreadPool());
        slow.createContext("/", exchange -> {
            try {
                // Nobody counts this latch down: await always waits the full 3 s.
                if (new CountDownLatch(1).await(3, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("The 3 s wait ended early.");
                }
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{\"status\":\"CAPTURED\",\"amount\":499.00,\"currency\":\"EUR\",\"paidWith\":\"PAYPAL\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        slow.start();
        try {
            String url = "http://127.0.0.1:" + slow.getAddress().getPort();
            RestClient.Builder loadBalanced = new RemoteClientsConfig().loadBalancedRestClientBuilder();
            TravelApi travels = RemoteClientsConfig.client(loadBalanced, url, "travel", TravelApi.class);
            PaymentApi api = new PaymentApi(RemoteClientsConfig.paymentBuilder(loadBalanced), url);

            assertThatThrownBy(() -> travels.get(TRAVEL)).isInstanceOf(DependencyUnavailableException.class);
            assertThat(api.capture(PAYMENT, CAPTURE))
                    .isEqualTo(new Done<>(new Captured("CAPTURED", new BigDecimal("499.00"), "EUR", "PAYPAL")));
        } finally {
            slow.stop(0);
        }
    }

    @Test
    void paymentWaitsFourSecondsTravelAndUserTwo() {
        assertThat(RemoteClientsConfig.PAYMENT_READ_TIMEOUT).hasSeconds(4);
        assertThat(RemoteClientsConfig.READ_TIMEOUT).hasSeconds(2);
        assertThat(RemoteClientsConfig.CONNECT_TIMEOUT).hasSeconds(1);
    }

    private static String problem(int status, String detail) {
        return "{\"type\":\"about:blank\",\"title\":\"x\",\"status\":" + status + ",\"detail\":\"" + detail
                + "\",\"instance\":\"/internal/payments/" + PAYMENT + "\"}";
    }
}
