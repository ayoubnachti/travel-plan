package com.travelplan.user.token;

import com.travelplan.user.account.User;
import java.time.Clock;
import java.time.Instant;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

/**
 * Issues the 15-minute RS256 access token (ADR-013). Claims: {@code sub} = user
 * id, {@code role}, {@code preferred_username}. Other services check it against
 * the JWKS (#15).
 */
@Component
public class AccessTokenIssuer {

    static final String ROLE_CLAIM = "role";
    static final String USERNAME_CLAIM = "preferred_username";

    private final JwtEncoder encoder;
    private final JwtProperties properties;
    private final Clock clock;

    AccessTokenIssuer(JwtEncoder encoder, JwtProperties properties, Clock clock) {
        this.encoder = encoder;
        this.properties = properties;
        this.clock = clock;
    }

    public AccessToken issue(User user) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(properties.issuer()).subject(user.getId().toString())
                .issuedAt(now).expiresAt(expiresAt).claim(ROLE_CLAIM, user.getRole().name())
                .claim(USERNAME_CLAIM, user.getUsername()).build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        String value = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new AccessToken(value, expiresAt);
    }
}
