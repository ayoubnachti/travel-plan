package com.travelplan.gateway.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

/**
 * Checks tokens with the user service's public key, read from its JWKS endpoint
 * inside the Docker network (ADR-013, docs/auth.md). Fetched on the first
 * request with a token, not at startup, then cached. Kept apart from
 * SecurityConfig so tests can use a local key instead.
 */
@Configuration(proxyBeanMethods = false)
class JwksDecoderConfig {

    @Bean
    ReactiveJwtDecoder jwtDecoder(@Value("${travelplan.jwt.jwks-uri}") String jwksUri,
            @Value("${travelplan.jwt.issuer}") String issuer) {
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwksUri).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        return decoder;
    }
}
