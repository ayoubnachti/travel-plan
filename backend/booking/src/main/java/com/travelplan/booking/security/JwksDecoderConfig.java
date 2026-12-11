package com.travelplan.booking.security;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;

/**
 * Checks tokens with the user service's public key, read from its JWKS endpoint
 * inside the Docker network (ADR-013, docs/auth.md). The key is fetched on the
 * first request with a token, not at startup, then cached in memory (Spring
 * Security default: 5 minutes). Kept apart from SecurityConfig so tests can use
 * a local key instead.
 */
@Configuration(proxyBeanMethods = false)
class JwksDecoderConfig {

    @Bean
    JwtDecoder jwtDecoder(@Value("${travelplan.jwt.jwks-uri}") String jwksUri,
            @Value("${travelplan.jwt.issuer}") String issuer) {
        // Short timeouts: if the user service is unreachable, fail the request fast
        // (401)
        // instead of holding it for the 30 s default.
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(2));
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwksUri).restOperations(new RestTemplate(requests))
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        return decoder;
    }
}
