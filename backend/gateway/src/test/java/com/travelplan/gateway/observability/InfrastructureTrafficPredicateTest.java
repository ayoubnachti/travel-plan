package com.travelplan.gateway.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.observation.Observation;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.observation.ClientRequestObservationContext;
import org.springframework.http.server.reactive.observation.ServerRequestObservationContext;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;

class InfrastructureTrafficPredicateTest {

    private final InfrastructureTrafficPredicate predicate = new InfrastructureTrafficPredicate();

    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/health", "/actuator/health/readiness", "/eureka",
            "/eureka/apps/GATEWAY"})
    void skipsHealthAndEurekaRequests(String path) {
        assertThat(predicate.test("http.server.requests", server(path))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/travels", "/", "/actuatorx", "/eurekas/apps", "/api/actuator/health"})
    void keepsOtherRequests(String path) {
        assertThat(predicate.test("http.server.requests", server(path))).isTrue();
    }

    @Test
    void skipsEurekaClientCalls() {
        assertThat(
                predicate.test("http.client.requests", client("http://discovery:8761/eureka/apps/GATEWAY/gateway:1")))
                .isFalse();
    }

    @Test
    void keepsOtherClientCalls() {
        assertThat(predicate.test("http.client.requests", client("http://user:8080/.well-known/jwks.json"))).isTrue();
    }

    @Test
    void keepsObservationsThatAreNotHttp() {
        assertThat(predicate.test("spring.security.filterchains", new Observation.Context())).isTrue();
    }

    @Test
    void keepsHttpObservationsWithoutACarrier() {
        ServerRequestObservationContext server = server("/actuator/health");
        server.setCarrier(null);
        ClientRequestObservationContext client = client("http://discovery:8761/eureka/apps/GATEWAY/gateway:1");
        client.setCarrier(null);

        assertThat(predicate.test("http.server.requests", server)).isTrue();
        assertThat(predicate.test("http.client.requests", client)).isTrue();
    }

    private static ServerRequestObservationContext server(String path) {
        return new ServerRequestObservationContext(MockServerHttpRequest.get(path).build(),
                new MockServerHttpResponse(), Map.of());
    }

    private static ClientRequestObservationContext client(String uri) {
        return new ClientRequestObservationContext(new MockClientHttpRequest(HttpMethod.PUT, URI.create(uri)));
    }
}
