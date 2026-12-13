package com.travelplan.gateway.error;

import com.travelplan.gateway.security.TestSecurity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The whole gateway with no service running: the handler is the one Spring uses
 * (not the default error JSON). This is what a client sees while a service has
 * no replica in Eureka, for example during a deploy.
 */
@SpringBootTest(properties = "eureka.client.enabled=false")
@Import(TestSecurity.class)
class GatewayErrorsTest {

    @Autowired
    private ApplicationContext context;

    private WebTestClient client;

    @BeforeEach
    void client() {
        client = WebTestClient.bindToApplicationContext(context).build();
    }

    @Test
    void serviceWithoutReplicaGives503ProblemDetail() {
        admin("/api/travels/ping").expectStatus().isEqualTo(503).expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON).expectBody().jsonPath("$.status")
                .isEqualTo(503).jsonPath("$.detail").isEqualTo(GatewayErrorHandler.UNAVAILABLE).jsonPath("$.timestamp")
                .doesNotExist().jsonPath("$.requestId").doesNotExist();
    }

    @Test
    void apiPathWithoutRouteGives404ProblemDetail() {
        admin("/api/nothing-here").expectStatus().isNotFound().expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON).expectBody().jsonPath("$.detail")
                .isEqualTo(GatewayErrorHandler.NO_ROUTE);
    }

    private WebTestClient.ResponseSpec admin(String path) {
        return client.get().uri(path).header("Authorization", "Bearer " + TestSecurity.token("ADMIN")).exchange();
    }
}
