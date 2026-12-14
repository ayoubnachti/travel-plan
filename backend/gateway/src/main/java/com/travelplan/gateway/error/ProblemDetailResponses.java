package com.travelplan.gateway.error;

import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import reactor.core.publisher.Mono;

/**
 * Writes an RFC 9457 ProblemDetail body (ADR-020) with the same fields as the
 * services: type, title, status, detail. Used for the gateway's own errors
 * (401/403 and routing failures), so every answer from the gateway has one
 * format.
 */
public final class ProblemDetailResponses {

    private ProblemDetailResponses() {
    }

    /**
     * Fixed texts only (never user input or exception messages), so plain string
     * building is safe here.
     */
    public static Mono<Void> write(ServerHttpResponse response, HttpStatus status, String detail) {
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        byte[] body = ("{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase() + "\",\"status\":"
                + status.value() + ",\"detail\":\"" + detail + "\"}").getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }
}
