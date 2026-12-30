package com.travelplan.payment.paypal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

import com.travelplan.payment.payment.PayMethod;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;

/**
 * The PayPal client as PayPalConfig builds it, against a fake PayPal: exact
 * order bodies, token cache, error statuses, and no user JWT ever sent.
 */
class PayPalClientTest {

    private static final String BASE = "https://paypal.test";
    private static final UUID PAYMENT_ID = UUID.fromString("5e4d3c2b-1a09-4876-9543-210fedcba987");
    private static final String RETURN_URL = "https://travel.test/my-trips";
    private static final String BASIC = "Basic " + Base64.getEncoder()
            .encodeToString("test-client-id:dev-only-paypal-secret".getBytes(StandardCharsets.UTF_8));
    private static final String PAYPAL_TOKEN = "A21-paypal-token";
    private static final PayPalProperties SETTINGS = new PayPalProperties("test-client-id", "dev-only-paypal-secret",
            BASE, RETURN_URL);

    private final MutableClock clock = new MutableClock(Instant.parse("2027-01-01T10:00:00Z"));
    private MockRestServiceServer server;
    private PayPalClient paypal;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = PayPalConfig.payPalRestClientBuilder();
        server = MockRestServiceServer.bindTo(builder).build();
        paypal = new PayPalClient(builder, SETTINGS, clock);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void paypalOrderBodyIsExactAndCarriesTheRequestId() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders")).andExpect(method(HttpMethod.POST))
                .andExpect(header("PayPal-Request-Id", PAYMENT_ID.toString())).andExpect(content().json("""
                        {
                          "intent": "CAPTURE",
                          "purchase_units": [
                            { "custom_id": "%s", "amount": { "currency_code": "EUR", "value": "499.00" } }
                          ],
                          "payment_source": {
                            "paypal": {
                              "experience_context": {
                                "shipping_preference": "NO_SHIPPING",
                                "return_url": "%s",
                                "cancel_url": "%s",
                                "user_action": "PAY_NOW"
                              }
                            }
                          }
                        }""".formatted(PAYMENT_ID, RETURN_URL, RETURN_URL), JsonCompareMode.STRICT))
                .andRespond(order("5O190127TN364715T"));

        String orderId = paypal.createOrder(PAYMENT_ID, PayMethod.PAYPAL, new BigDecimal("499.00"), "EUR");

        assertThat(orderId).isEqualTo("5O190127TN364715T");
        server.verify();
    }

    @Test
    void cardOrderBodyIsExactAnd499IsSentAs499Point00() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders"))
                .andExpect(header("PayPal-Request-Id", PAYMENT_ID.toString())).andExpect(content().json("""
                        {
                          "intent": "CAPTURE",
                          "purchase_units": [
                            { "custom_id": "%s", "amount": { "currency_code": "EUR", "value": "499.00" } }
                          ],
                          "payment_source": {
                            "card": {
                              "attributes": { "verification": { "method": "SCA_WHEN_REQUIRED" } },
                              "experience_context": {
                                "shipping_preference": "NO_SHIPPING",
                                "return_url": "%s",
                                "cancel_url": "%s"
                              }
                            }
                          }
                        }""".formatted(PAYMENT_ID, RETURN_URL, RETURN_URL), JsonCompareMode.STRICT))
                .andRespond(order("ORDER-CARD"));

        assertThat(paypal.createOrder(PAYMENT_ID, PayMethod.CARD, new BigDecimal("499"), "EUR"))
                .isEqualTo("ORDER-CARD");
        server.verify();
    }

    @Test
    void tokenIsReusedThenRenewed60SecondsBeforeItExpires() {
        expectToken(3600);
        expectOrder("ORDER-1");
        expectOrder("ORDER-2"); // 59 min later, same token
        expectToken(3600); // 60 s before expiry: a new one
        expectOrder("ORDER-3");

        paypal.createOrder(PAYMENT_ID, PayMethod.PAYPAL, BigDecimal.TEN, "EUR");
        clock.advance(Duration.ofSeconds(3539));
        paypal.createOrder(PAYMENT_ID, PayMethod.PAYPAL, BigDecimal.TEN, "EUR");
        clock.advance(Duration.ofSeconds(1));
        assertThat(paypal.createOrder(PAYMENT_ID, PayMethod.PAYPAL, BigDecimal.TEN, "EUR")).isEqualTo("ORDER-3");

        server.verify();
    }

    @Test
    void unauthorizedOrderForgetsTheToken() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders")).andRespond(withUnauthorizedRequest());
        expectToken(3600); // the next request asks for a new token
        expectOrder("ORDER-2");

        assertThatThrownBy(() -> paypal.createOrder(PAYMENT_ID, PayMethod.CARD, BigDecimal.TEN, "EUR"))
                .isInstanceOf(PayPalUnavailableException.class).hasMessage(PayPalUnavailableException.MESSAGE);
        assertThat(paypal.createOrder(PAYMENT_ID, PayMethod.CARD, BigDecimal.TEN, "EUR")).isEqualTo("ORDER-2");

        server.verify();
    }

    @Test
    void unprocessableOrderGives503() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders")).andRespond(
                withStatus(HttpStatus.UNPROCESSABLE_CONTENT).contentType(MediaType.APPLICATION_JSON).body("""
                        {"name":"UNPROCESSABLE_ENTITY","debug_id":"f1d2c3b4a5",
                         "details":[{"issue":"CURRENCY_NOT_SUPPORTED","description":"x"}]}"""));

        assertUnavailable();
    }

    @Test
    void serverErrorGives503() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders")).andRespond(withServerError());

        assertUnavailable();
    }

    @Test
    void timeoutGives503() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertUnavailable();
    }

    @Test
    void answerWithoutAnIdGives503() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders"))
                .andRespond(withSuccess("{\"status\":\"CREATED\"}", MediaType.APPLICATION_JSON));

        assertUnavailable();
    }

    @Test
    void refusedTokenGives503WithoutAnOrderCall() {
        server.expect(requestTo(BASE + "/v1/oauth2/token")).andRespond(withUnauthorizedRequest()
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"invalid_client\"}"));

        assertUnavailable();
    }

    @Test
    void tokenTimeoutGives503() {
        server.expect(requestTo(BASE + "/v1/oauth2/token"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertUnavailable();
    }

    /**
     * The user's JWT is in the security context, as during a real request. PayPal
     * receives Basic auth on the token call and its own token on the order, never
     * our JWT.
     */
    @Test
    void userJwtIsNeverSentToPayPal() {
        Jwt jwt = new Jwt("our-user-jwt", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "RS256"),
                Map.of("sub", "8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        server.expect(requestTo(BASE + "/v1/oauth2/token")).andExpect(onlyAuthorization(BASIC)).andRespond(token(3600));
        server.expect(requestTo(BASE + "/v2/checkout/orders")).andExpect(onlyAuthorization("Bearer " + PAYPAL_TOKEN))
                .andRespond(order("ORDER-1"));

        paypal.createOrder(PAYMENT_ID, PayMethod.CARD, BigDecimal.TEN, "EUR");

        server.verify();
    }

    @Test
    void secretAndTokenAreNeverPrinted() {
        assertThat(SETTINGS.toString()).contains("test-client-id").doesNotContain("dev-only-paypal-secret");
        assertThat(new PayPalClient.AccessToken(PAYPAL_TOKEN, Instant.EPOCH).toString()).doesNotContain(PAYPAL_TOKEN);
        assertThat(new PayPalClient.TokenResponse(PAYPAL_TOKEN, 3600).toString()).doesNotContain(PAYPAL_TOKEN);
    }

    // ------------------------------------------------- read order, capture, refund
    // (step 2)

    private static final String CAPTURE_ID = "3C679366HH908993F";
    private static final String REQUEST_ID = PAYMENT_ID + "-9d2f6c1a-5b7e-4c3d-9e8f-102938475665";

    @Test
    void getOrderIsAPlainGetWithPayPalsToken() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1")).andExpect(method(HttpMethod.GET))
                .andExpect(onlyAuthorization("Bearer " + PAYPAL_TOKEN))
                .andExpect(request -> assertThat(request.getHeaders().containsHeader("PayPal-Request-Id")).isFalse())
                .andExpect(content().string(""))
                .andRespond(withSuccess(orderJson("APPROVED", null, "paypal"), MediaType.APPLICATION_JSON));

        PayPalAnswer<PayPalOrder> answer = paypal.getOrder("ORDER-1");

        assertThat(answer)
                .isEqualTo(new PayPalAnswer.Ok<>(new PayPalOrder("ORDER-1", "APPROVED", null, PayMethod.PAYPAL)));
        server.verify();
    }

    @Test
    void captureRequestIsExact() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1/capture")).andExpect(method(HttpMethod.POST))
                .andExpect(onlyAuthorization("Bearer " + PAYPAL_TOKEN))
                .andExpect(header("Prefer", "return=representation")).andExpect(header("PayPal-Request-Id", REQUEST_ID))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string("{}")).andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON).body(orderJson("COMPLETED", "COMPLETED", "card")));

        PayPalAnswer<PayPalOrder> answer = paypal.captureOrder("ORDER-1", REQUEST_ID);

        assertThat(answer).isEqualTo(new PayPalAnswer.Ok<>(new PayPalOrder("ORDER-1", "COMPLETED",
                new PayPalOrder.Capture(CAPTURE_ID, "COMPLETED"), PayMethod.CARD)));
        server.verify();
    }

    /**
     * The order's own status says COMPLETED, the capture says DECLINED: the client
     * hands both over, and SettlementService refuses on the capture's.
     */
    @Test
    void completedOrderWithADeclinedCaptureKeepsTheCapturesStatus() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1/capture"))
                .andRespond(withSuccess(orderJson("COMPLETED", "DECLINED", "card"), MediaType.APPLICATION_JSON));

        PayPalOrder order = ((PayPalAnswer.Ok<PayPalOrder>) paypal.captureOrder("ORDER-1", REQUEST_ID)).value();

        assertThat(order.status()).isEqualTo("COMPLETED");
        assertThat(order.capture().status()).isEqualTo("DECLINED");
    }

    @Test
    void paymentSourceGivesPaidWith() {
        assertThat(PayPalClient.order(orderJson("COMPLETED", "COMPLETED", "paypal").getBytes()).paidWith())
                .isEqualTo(PayMethod.PAYPAL);
        assertThat(PayPalClient.order(orderJson("COMPLETED", "COMPLETED", "card").getBytes()).paidWith())
                .isEqualTo(PayMethod.CARD);
        assertThat(PayPalClient.order(orderJson("COMPLETED", "COMPLETED", "venmo").getBytes()).paidWith()).isNull();
        assertThat(PayPalClient.order(orderJson("COMPLETED", "COMPLETED", null).getBytes()).paidWith()).isNull();
    }

    @Test
    void orderWithoutACaptureHasNone() {
        assertThat(PayPalClient.order("{\"id\":\"O\",\"status\":\"COMPLETED\"}".getBytes()).capture()).isNull();
        assertThat(PayPalClient
                .order("{\"id\":\"O\",\"status\":\"COMPLETED\",\"purchase_units\":[{\"payments\":{\"captures\":[]}}]}"
                        .getBytes())
                .capture()).isNull();
        assertThat(PayPalClient.order("{\"id\":\"O\",\"purchase_units\":[{}]}".getBytes()).capture()).isNull();
    }

    @Test
    void refundRequestIsExact() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/payments/captures/" + CAPTURE_ID + "/refund"))
                .andExpect(method(HttpMethod.POST)).andExpect(onlyAuthorization("Bearer " + PAYPAL_TOKEN))
                .andExpect(header("PayPal-Request-Id", PAYMENT_ID + "-refund"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string("{}"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":\"1JU08902781691411\",\"status\":\"COMPLETED\",\"links\":[]}"));

        PayPalAnswer<PayPalRefund> answer = paypal.refundCapture(CAPTURE_ID, PAYMENT_ID + "-refund");

        assertThat(answer).isEqualTo(new PayPalAnswer.Ok<>(new PayPalRefund("1JU08902781691411", "COMPLETED")));
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ORDER_ALREADY_CAPTURED", "ORDER_NOT_APPROVED", "PAYER_ACTION_REQUIRED",
            "ORDER_COMPLETION_IN_PROGRESS", "INSTRUMENT_DECLINED", "PAYER_CANNOT_PAY"})
    void capture422GivesTheIssue(String issue) {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1/capture")).andRespond(error(422, issue));

        assertThat(paypal.captureOrder("ORDER-1", REQUEST_ID))
                .isEqualTo(new PayPalAnswer.HttpError<>(422, issue, "f1d2c3b4a5"));
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 429, 500, 503})
    void captureErrorStatusIsHandedOver(int status) {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1/capture"))
                .andRespond(withRawStatus(status).body("not json"));

        assertThat(paypal.captureOrder("ORDER-1", REQUEST_ID))
                .isEqualTo(new PayPalAnswer.HttpError<>(status, null, null));
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 429, 500})
    void readOrderErrorStatusIsHandedOver(int status) {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1")).andRespond(withRawStatus(status));

        assertThat(paypal.getOrder("ORDER-1")).isEqualTo(new PayPalAnswer.HttpError<>(status, null, null));
        server.verify();
    }

    @Test
    void refundAlreadyDoneGivesTheIssue() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/payments/captures/" + CAPTURE_ID + "/refund"))
                .andRespond(error(422, "CAPTURE_FULLY_REFUNDED"));

        assertThat(paypal.refundCapture(CAPTURE_ID, PAYMENT_ID + "-refund"))
                .isEqualTo(new PayPalAnswer.HttpError<>(422, "CAPTURE_FULLY_REFUNDED", "f1d2c3b4a5"));
    }

    @Test
    void unauthorizedCaptureForgetsTheToken() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1/capture")).andRespond(withUnauthorizedRequest());
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1"))
                .andRespond(withSuccess(orderJson("APPROVED", null, null), MediaType.APPLICATION_JSON));

        assertThat(paypal.captureOrder("ORDER-1", REQUEST_ID)).isInstanceOf(PayPalAnswer.HttpError.class);
        assertThat(paypal.getOrder("ORDER-1")).isInstanceOf(PayPalAnswer.Ok.class);
        server.verify();
    }

    @Test
    void timeoutGivesNoAnswerOnEveryCall() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1/capture"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));
        server.expect(requestTo(BASE + "/v2/payments/captures/" + CAPTURE_ID + "/refund"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThat(paypal.getOrder("ORDER-1")).isEqualTo(new PayPalAnswer.NoAnswer<>());
        assertThat(paypal.captureOrder("ORDER-1", REQUEST_ID)).isEqualTo(new PayPalAnswer.NoAnswer<>());
        assertThat(paypal.refundCapture(CAPTURE_ID, "r")).isEqualTo(new PayPalAnswer.NoAnswer<>());
        server.verify();
    }

    @Test
    void noTokenGivesNoAnswerWithoutTheCall() {
        server.expect(requestTo(BASE + "/v1/oauth2/token")).andRespond(withServerError());

        assertThat(paypal.captureOrder("ORDER-1", REQUEST_ID)).isEqualTo(new PayPalAnswer.NoAnswer<>());
        server.verify();
    }

    @Test
    void unreadableSuccessBodyGivesNoAnswer() {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1/capture"))
                .andRespond(withSuccess("<html>", MediaType.TEXT_HTML));

        assertThat(paypal.captureOrder("ORDER-1", REQUEST_ID)).isEqualTo(new PayPalAnswer.NoAnswer<>());
    }

    @Test
    void userJwtIsNeverSentOnReadCaptureOrRefund() {
        Jwt jwt = new Jwt("our-user-jwt", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "RS256"),
                Map.of("sub", "8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        String bearer = "Bearer " + PAYPAL_TOKEN;

        server.expect(requestTo(BASE + "/v1/oauth2/token")).andExpect(onlyAuthorization(BASIC)).andRespond(token(3600));
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1")).andExpect(onlyAuthorization(bearer))
                .andRespond(withSuccess(orderJson("APPROVED", null, null), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1/capture")).andExpect(onlyAuthorization(bearer))
                .andRespond(withSuccess(orderJson("COMPLETED", "COMPLETED", "paypal"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/v2/payments/captures/" + CAPTURE_ID + "/refund"))
                .andExpect(onlyAuthorization(bearer))
                .andRespond(withSuccess("{\"id\":\"R\",\"status\":\"COMPLETED\"}", MediaType.APPLICATION_JSON));

        paypal.getOrder("ORDER-1");
        paypal.captureOrder("ORDER-1", REQUEST_ID);
        paypal.refundCapture(CAPTURE_ID, "r");

        server.verify();
    }

    // ------------------------------------------------- timeouts and the no-answer
    // log

    @Test
    void paypalConnectsWithin2SecondsForEveryCall() {
        assertThat(PayPalConfig.payPalHttpClient().connectTimeout()).contains(Duration.ofSeconds(2));
        assertThat(PayPalConfig.CONNECT_TIMEOUT).isEqualTo(Duration.ofSeconds(2));
    }

    @ParameterizedTest
    @CsvSource({"/v1/oauth2/token, 3", "/v2/checkout/orders, 3", "/v2/checkout/orders/ORDER-1, 3",
            "/v2/checkout/orders/ORDER-1/capture, 10", "/v2/payments/captures/3C679366HH908993F/refund, 10"})
    void captureAndRefundWait10SecondsForAnAnswerAndTheOtherCalls3(String path, long seconds) {
        assertThat(PayPalConfig.readTimeout(URI.create(BASE + path))).isEqualTo(Duration.ofSeconds(seconds));
    }

    /** Every PayPal call, as it fails without an answer. */
    enum Call {
        TOKEN("token", "/v1/oauth2/token"), CREATE_ORDER("create order", "/v2/checkout/orders"), READ_ORDER(
                "read order",
                "/v2/checkout/orders/ORDER-1"), CAPTURE("capture", "/v2/checkout/orders/ORDER-1/capture"), REFUND(
                        "refund", "/v2/payments/captures/" + CAPTURE_ID + "/refund");

        final String name;
        final String path;

        Call(String name, String path) {
            this.name = name;
            this.path = path;
        }
    }

    /** Calls it, with a token first when the call needs one. */
    private void fail(Call call, org.springframework.test.web.client.ResponseCreator failure) {
        if (call != Call.TOKEN) {
            expectToken(3600);
        }
        server.expect(requestTo(BASE + call.path)).andRespond(failure);
        switch (call) {
            case TOKEN, CREATE_ORDER ->
                assertThatThrownBy(() -> paypal.createOrder(PAYMENT_ID, PayMethod.PAYPAL, BigDecimal.TEN, "EUR"))
                        .isInstanceOf(PayPalUnavailableException.class);
            case READ_ORDER -> assertThat(paypal.getOrder("ORDER-1")).isEqualTo(new PayPalAnswer.NoAnswer<>());
            case CAPTURE ->
                assertThat(paypal.captureOrder("ORDER-1", REQUEST_ID)).isEqualTo(new PayPalAnswer.NoAnswer<>());
            case REFUND ->
                assertThat(paypal.refundCapture(CAPTURE_ID, REQUEST_ID)).isEqualTo(new PayPalAnswer.NoAnswer<>());
        }
        server.verify();
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    @ExtendWith(OutputCaptureExtension.class)
    void everyCallLogsTheRootCauseAndHowLongItTook(Call call, CapturedOutput output) {
        fail(call, withException(new HttpConnectTimeoutException("HTTP connect timed out")));

        assertThat(output.getOut()).containsPattern("PayPal " + call.name
                + " failed after \\d+ ms: ResourceAccessException, root cause HttpConnectTimeoutException");
    }

    @ParameterizedTest
    @MethodSource("rootCauses")
    @ExtendWith(OutputCaptureExtension.class)
    void theRootCauseIsNamed(IOException cause, CapturedOutput output) {
        fail(Call.CAPTURE, withException(cause));

        assertThat(output.getOut()).contains("root cause " + cause.getClass().getSimpleName());
    }

    static Stream<IOException> rootCauses() {
        return Stream.of(new HttpConnectTimeoutException("x"), new HttpTimeoutException("x"),
                new UnknownHostException("x"), new ConnectException("x"), new SocketTimeoutException("x"));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void theLogSaysHowManyMillisecondsTheCallTook(CapturedOutput output) {
        fail(Call.READ_ORDER, request -> {
            try {
                Thread.sleep(120);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new HttpTimeoutException("request timed out");
        });

        Matcher logged = Pattern.compile("PayPal read order failed after (\\d+) ms").matcher(output.getOut());
        assertThat(logged.find()).isTrue();
        assertThat(Long.parseLong(logged.group(1))).isBetween(120L, 2_000L);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void anUnreadableBodyLogsItsCauseToo(CapturedOutput output) {
        expectToken(3600);
        server.expect(requestTo(BASE + "/v2/checkout/orders/ORDER-1/capture"))
                .andRespond(withSuccess("<html>", MediaType.TEXT_HTML));

        paypal.captureOrder("ORDER-1", REQUEST_ID);

        assertThat(output.getOut()).containsPattern("PayPal capture failed after \\d+ ms: \\w+, root cause \\w+");
    }

    /**
     * The exception's message holds the URL, and the request holds ids, the token
     * and the body: none of it reaches the log.
     */
    @ParameterizedTest
    @EnumSource(Call.class)
    @ExtendWith(OutputCaptureExtension.class)
    void theNoAnswerLogNeverHoldsTheRequest(Call call, CapturedOutput output) {
        fail(call, withException(new UnknownHostException("message-must-not-be-logged")));

        assertThat(output.getOut()).contains("root cause UnknownHostException").doesNotContain(BASE)
                .doesNotContain("paypal.test").doesNotContain(call.path).doesNotContain("message-must-not-be-logged")
                .doesNotContain("I/O error").doesNotContain(PAYMENT_ID.toString()).doesNotContain(REQUEST_ID)
                .doesNotContain(PAYPAL_TOKEN).doesNotContain("dev-only-paypal-secret").doesNotContain("test-client-id")
                .doesNotContain("Bearer").doesNotContain("Basic").doesNotContain("grant_type")
                .doesNotContain("CAPTURE\"").doesNotContain("499.00");
    }

    /**
     * An order as PayPal returns it; {@code captureStatus} null means no capture.
     */
    private static String orderJson(String status, String captureStatus, String source) {
        String units = captureStatus == null
                ? "[{\"reference_id\":\"default\"}]"
                : """
                        [{"reference_id":"default","payments":{"captures":[
                          {"id":"%s","status":"%s","amount":{"currency_code":"EUR","value":"499.00"}}]}}]"""
                        .formatted(CAPTURE_ID, captureStatus);
        String paymentSource = source == null ? "" : ",\"payment_source\":{\"%s\":{\"name\":{}}}".formatted(source);
        return "{\"id\":\"ORDER-1\",\"status\":\"%s\",\"purchase_units\":%s%s}".formatted(status, units, paymentSource);
    }

    private static org.springframework.test.web.client.ResponseCreator error(int status, String issue) {
        return withRawStatus(status).contentType(MediaType.APPLICATION_JSON).body("""
                {"name":"UNPROCESSABLE_ENTITY","debug_id":"f1d2c3b4a5",
                 "details":[{"issue":"%s","description":"x"}]}""".formatted(issue));
    }

    private void assertUnavailable() {
        assertThatThrownBy(() -> paypal.createOrder(PAYMENT_ID, PayMethod.PAYPAL, BigDecimal.TEN, "EUR"))
                .isInstanceOf(PayPalUnavailableException.class).hasMessage(PayPalUnavailableException.MESSAGE);
        server.verify();
    }

    private void expectToken(long expiresIn) {
        server.expect(requestTo(BASE + "/v1/oauth2/token")).andExpect(method(HttpMethod.POST))
                .andExpect(onlyAuthorization(BASIC))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string("grant_type=client_credentials")).andRespond(token(expiresIn));
    }

    private void expectOrder(String id) {
        server.expect(requestTo(BASE + "/v2/checkout/orders")).andExpect(onlyAuthorization("Bearer " + PAYPAL_TOKEN))
                .andRespond(order(id));
    }

    private static org.springframework.test.web.client.ResponseCreator token(long expiresIn) {
        return withSuccess("""
                {"scope":"https://uri.paypal.com/services/payments","access_token":"%s","token_type":"Bearer",
                 "app_id":"APP-80W284485P519543T","expires_in":%d,"nonce":"n"}""".formatted(PAYPAL_TOKEN, expiresIn),
                MediaType.APPLICATION_JSON);
    }

    private static org.springframework.test.web.client.ResponseCreator order(String id) {
        return withSuccess("""
                {"id":"%s","status":"PAYER_ACTION_REQUIRED","links":[]}""".formatted(id), MediaType.APPLICATION_JSON);
    }

    /** Exactly one Authorization header, with this value. */
    private static RequestMatcher onlyAuthorization(String expected) {
        return request -> assertThat(request.getHeaders().get(HttpHeaders.AUTHORIZATION)).containsExactly(expected);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
