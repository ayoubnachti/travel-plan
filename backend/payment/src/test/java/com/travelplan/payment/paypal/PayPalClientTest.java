package com.travelplan.payment.paypal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

import com.travelplan.payment.payment.PayMethod;
import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
