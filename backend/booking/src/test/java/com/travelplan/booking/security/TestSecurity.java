package com.travelplan.booking.security;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * For web slice tests: the real SecurityConfig with a test keypair instead of
 * the user service's JWKS endpoint, and helpers to mint tokens like the user
 * service does (copied from backend/user).
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(SecurityConfig.class)
public class TestSecurity {

    public static final String ISSUER = "travel-plan-user";
    private static final KeyPair KEYS = newKeyPair();

    @Bean
    JwtDecoder jwtDecoder() {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
        return decoder;
    }

    /** A valid token for {@code role}, issued now. */
    public static String token(String role) {
        return token(role, ISSUER, Instant.now(), KEYS);
    }

    public static String token(String role, String issuer, Instant issuedAt, KeyPair keys) {
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(issuer).subject("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11")
                .issuedAt(issuedAt).expiresAt(issuedAt.plus(Duration.ofMinutes(15))).claim("role", role)
                .claim("preferred_username", role.toLowerCase()).build();
        NimbusJwtEncoder encoder = NimbusJwtEncoder
                .withKeyPair((RSAPublicKey) keys.getPublic(), (RSAPrivateKey) keys.getPrivate()).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
    }

    public static KeyPair keys() {
        return KEYS;
    }

    public static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
