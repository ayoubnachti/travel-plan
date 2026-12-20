package com.travelplan.user.auth;

import com.travelplan.user.account.User;
import com.travelplan.user.account.UserDtos.SignUpRequest;
import com.travelplan.user.account.UserRepository;
import com.travelplan.user.account.UserService;
import com.travelplan.user.token.AccessTokenIssuer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Sign-up, login, refresh and logout (ADR-013). The refresh token is 32 random
 * bytes; only its SHA-256 hash is stored. Every refresh revokes the used token
 * and issues a new one (rotation).
 */
@Service
public class AuthService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserService userService;
    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final AccessTokenIssuer accessTokenIssuer;
    private final AuthProperties properties;
    private final Clock clock;
    /**
     * Checked against when the username is unknown, so both cases take about the
     * same time. Hash of a random value made at startup: no password can match it.
     */
    private final String dummyHash;

    AuthService(UserService userService, UserRepository users, RefreshTokenRepository refreshTokens,
            PasswordEncoder passwordEncoder, AccessTokenIssuer accessTokenIssuer, AuthProperties properties,
            Clock clock) {
        this.userService = userService;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.passwordEncoder = passwordEncoder;
        this.accessTokenIssuer = accessTokenIssuer;
        this.properties = properties;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /**
     * Creates the TRAVELER account and logs it in (TP-99). One transaction: no
     * account without its session, and no session without its account.
     */
    @Transactional
    public Session register(SignUpRequest request) {
        return startSession(userService.signUp(request));
    }

    @Transactional
    public Session login(String username, String password) {
        User user = users.findByUsername(username.toLowerCase(Locale.ROOT)).orElse(null);
        if (user == null) {
            passwordEncoder.matches(password, dummyHash);
            throw new InvalidCredentialsException();
        }
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new InvalidCredentialsException();
        }
        return startSession(user);
    }

    /**
     * Rotates the refresh token. A token that was already used ends every session
     * of its user: only a copy of a stolen token can come back after rotation. The
     * revocation is kept even though the request fails (noRollbackFor).
     */
    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public Session refresh(String rawRefreshToken) {
        if (!StringUtils.hasText(rawRefreshToken)) {
            throw new InvalidRefreshTokenException();
        }
        RefreshToken token = refreshTokens.findByTokenHashForUpdate(hash(rawRefreshToken))
                .orElseThrow(InvalidRefreshTokenException::new);
        Instant now = clock.instant();
        if (token.getRevokedAt() != null) {
            refreshTokens.revokeAllForUser(token.getUser().getId(), now);
            throw new InvalidRefreshTokenException();
        }
        if (!token.isActive(now)) {
            throw new InvalidRefreshTokenException();
        }
        token.revoke(now);
        return startSession(token.getUser());
    }

    /**
     * Revokes the refresh token if it exists. Logging out twice is not an error.
     */
    @Transactional
    public void logout(String rawRefreshToken) {
        if (!StringUtils.hasText(rawRefreshToken)) {
            return;
        }
        refreshTokens.findByTokenHashForUpdate(hash(rawRefreshToken)).ifPresent(token -> token.revoke(clock.instant()));
    }

    private Session startSession(User user) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.refreshTokenTtl());
        refreshTokens.save(new RefreshToken(user, hash(raw), expiresAt));
        return new Session(accessTokenIssuer.issue(user), raw, expiresAt, now);
    }

    /**
     * SHA-256, hex. A fast hash is enough: the token is 256 random bits, it can't
     * be guessed.
     */
    static String hash(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java runtime", e);
        }
    }
}
