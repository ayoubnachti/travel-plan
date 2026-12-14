package com.travelplan.gateway.error;

import java.io.IOException;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

/**
 * Every error the gateway itself produces is a ProblemDetail (ADR-020), not
 * Spring's default error JSON. Runs before Spring Boot's default handler (order
 * -1). Main cases (ADR-003):
 * <ul>
 * <li>no running replica of the service (Eureka lists none): 503;</li>
 * <li>the chosen replica can't be reached or cut the connection (killed,
 * stopping): 503;</li>
 * <li>the replica is too slow: 504;</li>
 * <li>no route for the path: 404.</li>
 * </ul>
 * Errors from a service are not touched: the service's own ProblemDetail passes
 * through. Exception messages are never sent (they name internal hosts).
 */
@Component
@Order(-2)
class GatewayErrorHandler implements WebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayErrorHandler.class);

    static final String UNAVAILABLE = "The service is not available right now. Try again in a few seconds.";
    static final String TIMEOUT = "The service took too long to answer. Try again in a few seconds.";
    static final String NO_ROUTE = "No API matches this path.";
    static final String UNEXPECTED = "Unexpected error.";

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            // Part of the answer is already sent: nothing can be changed any more.
            return Mono.error(ex);
        }
        HttpStatus status = statusFor(ex);
        String path = exchange.getRequest().getPath().value();
        if (status == HttpStatus.SERVICE_UNAVAILABLE || status == HttpStatus.GATEWAY_TIMEOUT) {
            log.warn("{} {} -> {}: {}", exchange.getRequest().getMethod(), path, status.value(), ex.toString());
        } else if (status.is5xxServerError()) {
            log.error("Unexpected error on {} {}", exchange.getRequest().getMethod(), path, ex);
        }
        return ProblemDetailResponses.write(exchange.getResponse(), status, detailFor(status));
    }

    static HttpStatus statusFor(Throwable ex) {
        if (ex instanceof ResponseStatusException rse) {
            HttpStatus status = HttpStatus.resolve(rse.getStatusCode().value());
            return status != null ? status : HttpStatus.INTERNAL_SERVER_ERROR;
        }
        if (causedBy(ex, TimeoutException.class)) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        // Connection errors with the replica: refused, connect timeout (Netty's are
        // ConnectExceptions), or reset / closed while it was answering (killed
        // mid-request).
        if (causedBy(ex, IOException.class)) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        }
        return HttpStatus.INTERNAL_SERVER_ERROR;
    }

    static String detailFor(HttpStatus status) {
        return switch (status) {
            case SERVICE_UNAVAILABLE -> UNAVAILABLE;
            case GATEWAY_TIMEOUT -> TIMEOUT;
            case NOT_FOUND -> NO_ROUTE;
            default -> status.is5xxServerError() ? UNEXPECTED : status.getReasonPhrase() + ".";
        };
    }

    private static boolean causedBy(Throwable ex, Class<? extends Throwable> type) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }
}
