package com.travelplan.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The audit checks (ADR-013) at the gateway: no token 401, bad tokens 401, a
 * valid token of any role passes, token routes open, nothing outside /api. The
 * services check the role. No service runs in this test, so a request the
 * gateway lets through ends in 503 (no instance): "passed" means "not 401 and
 * not 403".
 */
@SpringBootTest(properties = "eureka.client.enabled=false")
@Import(TestSecurity.class)
class GatewaySecurityTest {

    private static final String API = "/api/travels/ping";

    @Autowired
    private ApplicationContext context;

    private WebTestClient client;

    @BeforeEach
    void client() {
        client = WebTestClient.bindToApplicationContext(context).build();
    }

    @Test
    void noTokenGives401ProblemDetailWithBearerChallenge() {
        client.get().uri(API).exchange().expectStatus().isUnauthorized().expectHeader()
                .valueEquals("WWW-Authenticate", "Bearer").expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON).expectBody().jsonPath("$.status")
                .isEqualTo(401);
    }

    @Test
    void everyRoleIsRoutedToEveryService() {
        for (String role : new String[]{"TRAVELER", "TRAVEL_MANAGER", "ADMIN"}) {
            for (String path : new String[]{"/api/users/me", "/api/travels/ping", "/api/bookings/ping",
                    "/api/payment-methods/ping"}) {
                passed(client.get().uri(path).header("Authorization", "Bearer " + TestSecurity.token(role)).exchange());
            }
        }
    }

    @Test
    void changedTokenGives401() {
        String[] parts = TestSecurity.token("TRAVELER").split("\\.");
        // Payload of an ADMIN token glued to the TRAVELER token's signature.
        String adminPayload = TestSecurity.token("ADMIN").split("\\.")[1];
        call(parts[0] + "." + adminPayload + "." + parts[2]).expectStatus().isUnauthorized();
    }

    @Test
    void expiredTokenGives401() {
        Instant longAgo = Instant.now().minus(Duration.ofMinutes(30));
        call(TestSecurity.token("ADMIN", TestSecurity.ISSUER, longAgo, TestSecurity.keys())).expectStatus()
                .isUnauthorized();
    }

    @Test
    void tokenSignedWithAnotherKeyGives401() {
        call(TestSecurity.token("ADMIN", TestSecurity.ISSUER, Instant.now(), TestSecurity.newKeyPair())).expectStatus()
                .isUnauthorized();
    }

    @Test
    void tokenRoutesAreOpenEvenWithAnExpiredToken() {
        Instant longAgo = Instant.now().minus(Duration.ofMinutes(30));
        String expired = TestSecurity.token("ADMIN", TestSecurity.ISSUER, longAgo, TestSecurity.keys());
        passed(client.post().uri("/api/auth/refresh").header("Authorization", "Bearer " + expired).exchange());
        passed(client.post().uri("/api/auth/login").exchange());
        passed(client.post().uri("/api/auth/register").exchange());
    }

    @Test
    void pathsOutsideTheApiAreRefused() {
        client.get().uri("/actuator/env").exchange().expectStatus().isUnauthorized();
        for (String path : new String[]{"/actuator/env", "/internal/bookings/active"}) {
            client.get().uri(path).header("Authorization", "Bearer " + TestSecurity.token("ADMIN")).exchange()
                    .expectStatus().isForbidden().expectBody().jsonPath("$.detail")
                    .isEqualTo("You don't have access to this API.");
        }
    }

    private WebTestClient.ResponseSpec call(String token) {
        return client.get().uri(API).header("Authorization", "Bearer " + token).exchange();
    }

    private static void passed(WebTestClient.ResponseSpec response) {
        response.expectStatus().value(status -> assertThat(status).isNotIn(401, 403));
    }
}
