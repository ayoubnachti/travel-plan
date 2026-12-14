package com.travelplan.gateway.error;

import static org.assertj.core.api.Assertions.assertThat;

import io.netty.channel.ConnectTimeoutException;
import java.net.ConnectException;
import java.net.SocketException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;
import reactor.test.StepVerifier;

/** Each gateway failure becomes a ProblemDetail without internal details. */
class GatewayErrorHandlerTest {

    private final GatewayErrorHandler handler = new GatewayErrorHandler();

    @Test
    void noInstanceGives503WithoutTheServiceName() {
        // What the load balancer filter throws when Eureka lists no replica.
        MockServerWebExchange exchange = handle(
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to find instance for travel"));

        assertProblem(exchange, HttpStatus.SERVICE_UNAVAILABLE, GatewayErrorHandler.UNAVAILABLE);
        assertThat(body(exchange)).doesNotContain("instance for travel");
    }

    @Test
    void deadReplicaGives503() {
        MockServerWebExchange exchange = handle(
                new IllegalStateException("wrapper", new ConnectException("Connection refused: /10.250.25.7:8080")));

        assertProblem(exchange, HttpStatus.SERVICE_UNAVAILABLE, GatewayErrorHandler.UNAVAILABLE);
        assertThat(body(exchange)).doesNotContain("10.250.25.7");
    }

    @Test
    void connectTimeoutGives503() {
        MockServerWebExchange exchange = handle(new ConnectTimeoutException("connection timed out"));

        assertProblem(exchange, HttpStatus.SERVICE_UNAVAILABLE, GatewayErrorHandler.UNAVAILABLE);
    }

    @Test
    void connectionResetMidAnswerGives503() {
        // A replica killed while it was answering (seen in the k6 kill test).
        MockServerWebExchange exchange = handle(new SocketException("Connection reset"));

        assertProblem(exchange, HttpStatus.SERVICE_UNAVAILABLE, GatewayErrorHandler.UNAVAILABLE);
    }

    @Test
    void slowReplicaGives504() {
        MockServerWebExchange exchange = handle(new TimeoutException("Did not observe any item"));

        assertProblem(exchange, HttpStatus.GATEWAY_TIMEOUT, GatewayErrorHandler.TIMEOUT);
    }

    @Test
    void unknownPathGives404() {
        MockServerWebExchange exchange = handle(new ResponseStatusException(HttpStatus.NOT_FOUND));

        assertProblem(exchange, HttpStatus.NOT_FOUND, GatewayErrorHandler.NO_ROUTE);
    }

    @Test
    void otherClientErrorKeepsItsStatus() {
        MockServerWebExchange exchange = handle(new ResponseStatusException(HttpStatus.METHOD_NOT_ALLOWED));

        assertProblem(exchange, HttpStatus.METHOD_NOT_ALLOWED, "Method Not Allowed.");
    }

    @Test
    void bugGives500WithoutTheMessage() {
        MockServerWebExchange exchange = handle(new IllegalStateException("secret internal detail"));

        assertProblem(exchange, HttpStatus.INTERNAL_SERVER_ERROR, GatewayErrorHandler.UNEXPECTED);
        assertThat(body(exchange)).doesNotContain("secret internal detail");
    }

    @Test
    void committedResponseIsLeftAlone() {
        MockServerWebExchange exchange = exchange();
        IllegalStateException error = new IllegalStateException("late");
        exchange.getResponse().setComplete().block();

        StepVerifier.create(handler.handle(exchange, error)).expectErrorMatches(e -> e == error).verify();
    }

    private MockServerWebExchange handle(Throwable error) {
        MockServerWebExchange exchange = exchange();
        handler.handle(exchange, error).block();
        return exchange;
    }

    private static MockServerWebExchange exchange() {
        return MockServerWebExchange.from(MockServerHttpRequest.get("/api/travels/ping"));
    }

    private static String body(MockServerWebExchange exchange) {
        return exchange.getResponse().getBodyAsString().block();
    }

    private static void assertProblem(MockServerWebExchange exchange, HttpStatus status, String detail) {
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(status);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(body(exchange)).isEqualTo("{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
                + "\",\"status\":" + status.value() + ",\"detail\":\"" + detail + "\"}");
    }
}
