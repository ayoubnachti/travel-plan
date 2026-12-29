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
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * <li>Any failure (timeout, error status, no order id) is
 * {@link PayPalUnavailableException} → 503. The log gets the status, PayPal's
 * {@code debug_id} and the issue names, never the secret, a token or a
 * header.</li>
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
            log.warn("PayPal create order failed: {}", e.getClass().getSimpleName());
            throw new PayPalUnavailableException(e);
        }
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
            log.warn("PayPal token failed: {}", e.getClass().getSimpleName());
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

    /** Logs PayPal's error (status, debug_id, issue names) and returns the 503. */
    private static PayPalUnavailableException failure(String call, ClientHttpResponse response) {
        String debugId = null;
        List<String> issues = List.of();
        int status = -1;
        try {
            status = response.getStatusCode().value();
            byte[] body = StreamUtils.copyToByteArray(response.getBody());
            if (body.length > 0) {
                ErrorResponse error = JSON.readValue(body, ErrorResponse.class);
                debugId = error.debugId();
                issues = error.details() == null
                        ? List.of()
                        : error.details().stream().map(ErrorDetail::issue).toList();
            }
        } catch (java.io.IOException | JacksonException _) {
            // Not PayPal's JSON error: the status is all there is to log.
        }
        log.warn("PayPal {} answered {}, debug_id {}, issues {}", call, status, debugId, issues);
        return new PayPalUnavailableException(null);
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
    record ErrorResponse(String name, @JsonProperty("debug_id") String debugId, List<ErrorDetail> details) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ErrorDetail(String issue) {
    }
}
