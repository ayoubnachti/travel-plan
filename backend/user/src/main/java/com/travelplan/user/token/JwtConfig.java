package com.travelplan.user.token;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.util.Assert;

/**
 * RS256 signing with the keypair from Vault. Both user replicas read the same
 * key, so tokens are valid on either replica and the key id (RFC 7638
 * thumbprint) is the same everywhere.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(JwtProperties.class)
class JwtConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    RSAPublicKey jwtPublicKey(JwtProperties properties) {
        return parsePublicKey(properties.publicKey());
    }

    @Bean
    RSAPrivateKey jwtPrivateKey(JwtProperties properties) {
        return parsePrivateKey(properties.privateKey());
    }

    /**
     * Signs tokens. Key id = RFC 7638 thumbprint of the public key
     * (NimbusJwtEncoder default).
     */
    @Bean
    JwtEncoder jwtEncoder(RSAPublicKey publicKey, RSAPrivateKey privateKey) {
        return NimbusJwtEncoder.withKeyPair(publicKey, privateKey).build();
    }

    /** Public part only, published on the JWKS endpoint. */
    @Bean
    JWKSet publicJwkSet(RSAPublicKey publicKey) throws JOSEException {
        RSAKey jwk = new RSAKey.Builder(publicKey).keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256)
                .keyIDFromThumbprint().build();
        return new JWKSet(jwk);
    }

    static RSAPublicKey parsePublicKey(String pem) {
        Assert.hasText(pem, "travelplan.jwt.public-key is empty: is secret/user/jwt in Vault?");
        return RsaKeyConverters.x509().convert(stream(pem));
    }

    static RSAPrivateKey parsePrivateKey(String pem) {
        Assert.hasText(pem, "travelplan.jwt.private-key is empty: is secret/user/jwt in Vault?");
        return RsaKeyConverters.pkcs8().convert(stream(pem));
    }

    private static ByteArrayInputStream stream(String pem) {
        return new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII));
    }
}
