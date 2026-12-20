package com.travelplan.gateway.security;

import com.travelplan.gateway.error.ProblemDetailResponses;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 401 and 403 as RFC 9457 ProblemDetail (ADR-020), same bodies as the services
 * (reactive version of their handlers). The 401 has a
 * {@code WWW-Authenticate: Bearer} header.
 */
class ProblemDetailSecurityHandlers implements ServerAuthenticationEntryPoint, ServerAccessDeniedHandler {

    @Override
    public Mono<Void> commence(ServerWebExchange exchange, AuthenticationException ex) {
        exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return ProblemDetailResponses.write(exchange.getResponse(), HttpStatus.UNAUTHORIZED,
                "Missing, invalid or expired access token.");
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, AccessDeniedException denied) {
        return ProblemDetailResponses.write(exchange.getResponse(), HttpStatus.FORBIDDEN,
                "You don't have access to this API.");
    }
}
