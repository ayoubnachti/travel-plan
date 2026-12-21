package com.travelplan.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.gateway.security.TestSecurity;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;

/**
 * Every path of docs/contracts.md section 1 "Gateway routes" reaches the right
 * service (TP-101). Each path is matched against the routes' own predicates, in
 * route order, like the gateway does. /internal/** has no route and is refused
 * by the gateway's security (outside /api/**).
 */
@SpringBootTest(properties = "eureka.client.enabled=false")
@Import(TestSecurity.class)
class GatewayRoutesTest {

    @Autowired
    private RouteLocator routes;

    @Autowired
    private ApplicationContext context;

    private WebTestClient client;

    @BeforeEach
    void client() {
        client = WebTestClient.bindToApplicationContext(context).build();
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"/api/search/travels, catalog", "/api/search/suggest, catalog", "/api/search/ping, catalog",
            "/api/recommendations, catalog", "/api/feedback, booking", "/api/reports, booking",
            "/api/stats/admin, booking", "/api/stats/managers/me, booking", "/api/bookings/me, booking",
            "/api/payments/config, payment"})
    void contractPathGoesToItsService(String path, String service) {
        assertThat(matchingRoutes(path)).as(path).first().isEqualTo(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/internal/payments/x/capture", "/internal/bookings/active"})
    void internalPathHasNoRouteAndIsRefused(String path) {
        assertThat(matchingRoutes(path)).as(path).isEmpty();
        client.get().uri(path).exchange().expectStatus().isUnauthorized();
        client.get().uri(path).header("Authorization", "Bearer " + TestSecurity.token("ADMIN")).exchange()
                .expectStatus().isForbidden().expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    /**
     * Ids of the routes whose predicate accepts a GET on {@code path}, in route
     * order.
     */
    private List<String> matchingRoutes(String path) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
        return routes.getRoutes().concatMap(route -> Flux.from(route.getPredicate().apply(exchange))
                .filter(Boolean::booleanValue).map(matched -> route.getId())).collectList().block();
    }
}
