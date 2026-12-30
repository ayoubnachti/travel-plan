package com.travelplan.payment.paypal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.travelplan.payment.payment.PayMethod;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * PayPal's REST API (Orders v2), as much as payment uses. Same account and keys
 * for {@code PAYPAL} and {@code CARD}.
 * <ul>
 * <li>Token: client credentials, kept in memory until 60 s before it expires,
 * forgotten when PayPal answers 401.</li>
 * <li>{@link #createOrder}: any failure (timeout, error status, no order id) is
 * {@link PayPalUnavailableException} → 503.</li>
 * <li>Read order, capture and refund (TP-105 step 2) never throw: they return a
 * {@link PayPalAnswer}, and service/SettlementService decides what it
 * means.</li>
 * <li>The log gets the status, PayPal's {@code debug_id} and the issue names,
 * never the secret, a token or a header. A call without an answer logs the
 * exception's class, its root cause's class and how long the call took, never
 * the request, its headers, its body or an exception message (it holds the
 * URL).</li>
 * </ul>
 */
public class PayPalClient {

    private static final Logger log = LoggerFactory.getLogger(PayPalClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration RENEW_BEFORE_EXPIRY = Duration.ofSeconds(60);

    private final RestClient http;
    private final PayPalProperties settings;
    private final Clock clock;

    private AccessToken token; // guarded by this

    PayPalClient(RestClient.Builder builder, PayPalProperties settings, Clock clock) {
        this.http = builder.baseUrl(settings.baseUrl()).build();
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * Creates an order that the buyer approves in the browser. No money moves.
     * {@code PayPal-Request-Id} is our payment id, so a repeated request gives the
     * same order.
     *
     * @return PayPal's order id
     */
    public String createOrder(UUID paymentId, PayMethod method, BigDecimal amount, String currency) {
        AccessToken current = token();
        long start = System.nanoTime();
        try {
            OrderResponse order = http.post().uri("/v2/checkout/orders")
                    .headers(headers -> headers.setBearerAuth(current.value()))
                    .header("PayPal-Request-Id", paymentId.toString()).contentType(MediaType.APPLICATION_JSON)
                    .body(orderBody(paymentId, method, amount, currency)).retrieve()
                    .onStatus(HttpStatusCode::isError, (request, response) -> {
                        if (response.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)) {
                            forget(current);
                        }
                        throw failure("create order", response);
                    }).body(OrderResponse.class);
            if (order == null || order.id() == null || order.id().isBlank()) {
                log.warn("PayPal create order answered without an order id");
                throw new PayPalUnavailableException(null);
            }
            return order.id();
        } catch (RestClientException e) {
            logNoAnswer("create order", e, start);
            throw new PayPalUnavailableException(e);
        }
    }

    /** {@code GET /v2/checkout/orders/{id}}: the order and its first capture. */
    public PayPalAnswer<PayPalOrder> getOrder(String orderId) {
        return send("read order", current -> http.get().uri("/v2/checkout/orders/{id}", orderId)
                .headers(headers -> headers.setBearerAuth(current.value())), PayPalClient::order);
    }

    /**
     * {@code POST /v2/checkout/orders/{id}/capture}. {@code Prefer:
     * return=representation}: the default (minimal) answer has no capture in it.
     * {@code PayPal-Request-Id} may be 1 to 10000 characters
     * (https://docs.paypal.ai/reference/api/rest/orders/capture-payment-for-order.md),
     * so {@code <payment id>-<booking id>} (73) fits.
     */
    public PayPalAnswer<PayPalOrder> captureOrder(String orderId, String requestId) {
        return send("capture", current -> http.post().uri("/v2/checkout/orders/{id}/capture", orderId)
                .headers(headers -> headers.setBearerAuth(current.value())).header("Prefer", "return=representation")
                .header("PayPal-Request-Id", requestId).contentType(MediaType.APPLICATION_JSON).body("{}"),
                PayPalClient::order);
    }

    /**
     * {@code POST /v2/payments/captures/{id}/refund} with an empty body: a full
     * refund.
     */
    public PayPalAnswer<PayPalRefund> refundCapture(String captureId, String requestId) {
        return send("refund",
                current -> http.post().uri("/v2/payments/captures/{id}/refund", captureId)
                        .headers(headers -> headers.setBearerAuth(current.value()))
                        .header("PayPal-Request-Id", requestId).contentType(MediaType.APPLICATION_JSON).body("{}"),
                body -> {
                    RefundJson refund = JSON.readValue(body, RefundJson.class);
                    return new PayPalRefund(refund.id(), refund.status());
                });
    }

    /**
     * One call that never throws: 2xx → {@link PayPalAnswer.Ok}, an error status →
     * {@link PayPalAnswer.HttpError} (logged, and a 401 forgets the token),
     * anything else → {@link PayPalAnswer.NoAnswer}.
     */
    private <T> PayPalAnswer<T> send(String call, Function<AccessToken, RestClient.RequestHeadersSpec<?>> request,
            Function<byte[], T> parse) {
        AccessToken current;
        try {
            current = token();
        } catch (PayPalUnavailableException _) {
            return new PayPalAnswer.NoAnswer<>(); // token() has logged why
        }
        long start = System.nanoTime();
        try {
            return request.apply(current).<PayPalAnswer<T>>exchange((req, response) -> {
                byte[] body = StreamUtils.copyToByteArray(response.getBody());
                if (response.getStatusCode().isError()) {
                    if (response.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)) {
                        forget(current);
                    }
                    PayPalError error = readError(body);
                    int status = response.getStatusCode().value();
                    log.warn("PayPal {} answered {}, debug_id {}, issues {}", call, status, error.debugId(),
                            error.issues());
                    return new PayPalAnswer.HttpError<>(status, error.issues().isEmpty() ? null : error.issues().get(0),
                            error.debugId());
                }
                return new PayPalAnswer.Ok<>(parse.apply(body));
            });
        } catch (RestClientException | JacksonException e) {
            logNoAnswer(call, e, start);
            return new PayPalAnswer.NoAnswer<>();
        }
    }

    /** Reads the order, its first capture and the {@code payment_source} key. */
    static PayPalOrder order(byte[] body) {
        OrderJson order = JSON.readValue(body, OrderJson.class);
        PayPalOrder.Capture capture = null;
        if (order.purchaseUnits() != null && !order.purchaseUnits().isEmpty()) {
            UnitJson unit = order.purchaseUnits().get(0);
            if (unit != null && unit.payments() != null && unit.payments().captures() != null
                    && !unit.payments().captures().isEmpty() && unit.payments().captures().get(0) != null) {
                CaptureJson first = unit.payments().captures().get(0);
                capture = new PayPalOrder.Capture(first.id(), first.status());
            }
        }
        PayMethod paidWith = null;
        if (order.paymentSource() != null) {
            if (order.paymentSource().containsKey("card")) {
                paidWith = PayMethod.CARD;
            } else if (order.paymentSource().containsKey("paypal")) {
                paidWith = PayMethod.PAYPAL;
            }
        }
        return new PayPalOrder(order.id(), order.status(), capture, paidWith);
    }

    /** The order body (docs/payment-api.md). */
    Map<String, Object> orderBody(UUID paymentId, PayMethod method, BigDecimal amount, String currency) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("shipping_preference", "NO_SHIPPING");
        context.put("return_url", settings.returnUrl());
        context.put("cancel_url", settings.returnUrl());

        Map<String, Object> source = new LinkedHashMap<>();
        if (method == PayMethod.CARD) {
            source.put("attributes", Map.of("verification", Map.of("method", "SCA_WHEN_REQUIRED")));
        } else {
            context.put("user_action", "PAY_NOW");
        }
        source.put("experience_context", context);

        Map<String, Object> unit = new LinkedHashMap<>();
        unit.put("custom_id", paymentId.toString());
        unit.put("amount", Map.of("currency_code", currency, "value", amount.setScale(2).toPlainString()));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("intent", "CAPTURE");
        body.put("purchase_units", List.of(unit));
        body.put("payment_source", Map.of(method == PayMethod.CARD ? "card" : "paypal", source));
        return body;
    }

    /**
     * The cached token, or a new one. Synchronized: concurrent requests wait for
     * one token call instead of each making one.
     */
    synchronized AccessToken token() {
        Instant now = clock.instant();
        if (token != null && now.isBefore(token.renewAt())) {
            return token;
        }
        long start = System.nanoTime();
        try {
            TokenResponse answer = http.post().uri("/v1/oauth2/token")
                    .headers(headers -> headers.setBasicAuth(settings.clientId(), settings.clientSecret(),
                            StandardCharsets.UTF_8))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body("grant_type=client_credentials").retrieve()
                    .onStatus(HttpStatusCode::isError, (request, response) -> {
                        throw failure("token", response);
                    }).body(TokenResponse.class);
            if (answer == null || answer.accessToken() == null || answer.accessToken().isBlank()) {
                log.warn("PayPal token answered without an access token");
                throw new PayPalUnavailableException(null);
            }
            token = new AccessToken(answer.accessToken(),
                    now.plusSeconds(answer.expiresIn()).minus(RENEW_BEFORE_EXPIRY));
            return token;
        } catch (RestClientException e) {
            logNoAnswer("token", e, start);
            throw new PayPalUnavailableException(e);
        }
    }

    /**
     * Forgets the token PayPal refused, unless another request already renewed it.
     */
    private synchronized void forget(AccessToken refused) {
        if (token == refused) {
            token = null;
        }
    }

    /**
     * A call that failed without a usable answer: the exception's class, the class
     * of its root cause (HttpConnectTimeoutException, HttpTimeoutException,
     * UnknownHostException...) and the milliseconds since {@code startNanos}. Class
     * names only: a message can hold the URL, and the request, its headers and its
     * body are never logged.
     */
    private static void logNoAnswer(String call, Exception e, long startNanos) {
        long millis = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
        Throwable root = NestedExceptionUtils.getMostSpecificCause(e);
        log.warn("PayPal {} failed after {} ms: {}, root cause {}", call, millis, e.getClass().getSimpleName(),
                root.getClass().getSimpleName());
    }

    /** Logs PayPal's error (status, debug_id, issue names) and returns the 503. */
    private static PayPalUnavailableException failure(String call, ClientHttpResponse response) {
        PayPalError error = new PayPalError(null, List.of());
        int status = -1;
        try {
            status = response.getStatusCode().value();
            error = readError(StreamUtils.copyToByteArray(response.getBody()));
        } catch (java.io.IOException _) {
            // No body: the status is all there is to log.
        }
        log.warn("PayPal {} answered {}, debug_id {}, issues {}", call, status, error.debugId(), error.issues());
        return new PayPalUnavailableException(null);
    }

    /** PayPal's JSON error body, or nothing when the body is something else. */
    private static PayPalError readError(byte[] body) {
        if (body.length == 0) {
            return new PayPalError(null, List.of());
        }
        try {
            ErrorResponse error = JSON.readValue(body, ErrorResponse.class);
            List<String> issues = error.details() == null
                    ? List.of()
                    : error.details().stream().map(ErrorDetail::issue).filter(Objects::nonNull).toList();
            return new PayPalError(error.debugId(), issues);
        } catch (JacksonException _) {
            return new PayPalError(null, List.of());
        }
    }

    private record PayPalError(String debugId, List<String> issues) {
    }

    /** A token in memory. {@link #toString()} hides it: it must never be logged. */
    record AccessToken(String value, Instant renewAt) {
        @Override
        public String toString() {
            return "AccessToken[value=***, renewAt=" + renewAt + "]";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(@JsonProperty("access_token") String accessToken, @JsonProperty("expires_in") long expiresIn) {
        @Override
        public String toString() {
            return "TokenResponse[accessToken=***, expiresIn=" + expiresIn + "]";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OrderResponse(String id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OrderJson(String id, String status, @JsonProperty("purchase_units") List<UnitJson> purchaseUnits,
            @JsonProperty("payment_source") Map<String, Object> paymentSource) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record UnitJson(PaymentsJson payments) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PaymentsJson(List<CaptureJson> captures) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CaptureJson(String id, String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RefundJson(String id, String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ErrorResponse(String name, @JsonProperty("debug_id") String debugId, List<ErrorDetail> details) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ErrorDetail(String issue) {
    }
}
