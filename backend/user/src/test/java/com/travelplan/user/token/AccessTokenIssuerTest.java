package com.travelplan.user.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.JOSEException;
import com.travelplan.user.account.Role;
import com.travelplan.user.account.User;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

class AccessTokenIssuerTest {

    private static final JwtConfig CONFIG = new JwtConfig();

    private static RSAPublicKey publicKey;
    private static RSAPrivateKey privateKey;

    @BeforeAll
    static void keys() throws NoSuchAlgorithmException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        // Same PEM shapes as the Vault seed (openssl genpkey / pkey -pubout), parsed
        // the same way.
        publicKey = JwtConfig.parsePublicKey(pem("PUBLIC KEY", pair.getPublic().getEncoded()));
        privateKey = JwtConfig.parsePrivateKey(pem("PRIVATE KEY", pair.getPrivate().getEncoded()));
    }

    private final User admin = new User("admin", "admin@travel-plan.local", "Administrator", "{bcrypt}hash",
            Role.ADMIN);

    @Test
    void tokenIsSignedWithRs256AndCarriesUserIdRoleAndUsername() {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        AccessToken token = issuer(now).issue(admin);

        Jwt jwt = decoderAt(now.plusSeconds(60)).decode(token.value());

        assertThat(jwt.getHeaders()).containsEntry("alg", "RS256").containsKey("kid");
        assertThat(jwt.getSubject()).isEqualTo(admin.getId().toString());
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("travel-plan-user");
        assertThat(jwt.getClaimAsString(AccessTokenIssuer.ROLE_CLAIM)).isEqualTo("ADMIN");
        assertThat(jwt.getClaimAsString(AccessTokenIssuer.USERNAME_CLAIM)).isEqualTo("admin");
        assertThat(jwt.getExpiresAt()).isEqualTo(now.plus(Duration.ofMinutes(15))).isEqualTo(token.expiresAt());
    }

    @Test
    void changedTokenIsRejected() {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        String[] parts = issuer(now).issue(admin).value().split("\\.");
        // Swap the payload for one that claims another role: the signature no longer
        // matches.
        String forged = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"sub\":\"x\",\"role\":\"ADMIN\",\"exp\":9999999999}".getBytes());
        NimbusJwtDecoder decoder = decoderAt(now);
        String tamperedToken = parts[0] + "." + forged + "." + parts[2];

        assertThatThrownBy(() -> decoder.decode(tamperedToken))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void expiredTokenIsRejected() {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        String token = issuer(now).issue(admin).value();
        NimbusJwtDecoder decoder = decoderAt(now.plus(Duration.ofMinutes(17)));

        // Default validator allows 60 s of clock skew.
        assertThatThrownBy(() -> decoder.decode(token))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void jwksPublishesThePublicKeyOnlyWithTheTokenKeyId() throws JOSEException {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        Jwt jwt = decoderAt(now).decode(issuer(now).issue(admin).value());
        JWKSet jwks = CONFIG.publicJwkSet(publicKey);

        Map<String, Object> json = new JwksController(jwks).jwks();

        @SuppressWarnings("unchecked")
        Map<String, Object> key = ((List<Map<String, Object>>) json.get("keys")).getFirst();
        assertThat(key).containsEntry("kty", "RSA").containsEntry("alg", "RS256").containsEntry("use", "sig")
                .containsEntry("kid", jwt.getHeaders().get("kid")).doesNotContainKeys("d", "p", "q", "dp", "dq", "qi");
    }

    @Test
    void emptyKeyFailsWithAClearMessage() {
        assertThatThrownBy(() -> JwtConfig.parsePrivateKey(" ")).hasMessageContaining("secret/user/jwt");
    }

    private AccessTokenIssuer issuer(Instant now) {
        JwtProperties properties = new JwtProperties("travel-plan-user", Duration.ofMinutes(15), null, null);
        return new AccessTokenIssuer(CONFIG.jwtEncoder(publicKey, privateKey), properties,
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private static NimbusJwtDecoder decoderAt(Instant now) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator();
        timestamps.setClock(Clock.fixed(now, ZoneOffset.UTC));
        decoder.setJwtValidator(timestamps);
        return decoder;
    }

    private static String pem(String type, byte[] der) {
        String body = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der);
        return "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n";
    }
}
