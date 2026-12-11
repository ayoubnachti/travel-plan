package com.travelplan.booking.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Checks tokens with the user service's public key, read from its JWKS endpoint
 * inside the Docker network (ADR-013, docs/auth.md). The key is fetched on the
 * first request with a token, not at startup, then cached in memory (Spring
 * Security default: 5 minutes). Default HTTP client: the only hook to change it
 * takes a RestTemplate, deprecated for removal. Kept apart from SecurityConfig
 * so tests can use a local key instead.
 */
@Configuration(proxyBeanMethods = false)
class JwksDecoderConfig {

    @Bean
    JwtDecoder jwtDecoder(@Value("${travelplan.jwt.jwks-uri}") String jwksUri,
            @Value("${travelplan.jwt.issuer}") String issuer) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwksUri).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        return decoder;
    }
}
