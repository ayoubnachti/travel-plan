package com.travelplan.user.token;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT settings (ADR-013). The keys are PEM text read from Vault
 * {@code secret/user/jwt}: a PKCS#8 private key and an X.509
 * (SubjectPublicKeyInfo) public key.
 */
@ConfigurationProperties("travelplan.jwt")
public record JwtProperties(String issuer, Duration accessTokenTtl, String privateKey, String publicKey) {
}
