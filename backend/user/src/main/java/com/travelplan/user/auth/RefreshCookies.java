package com.travelplan.user.auth;

import java.time.Duration;
import java.time.Instant;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The refresh cookie (ADR-013): HttpOnly (no JavaScript access), Secure,
 * SameSite=Strict, and sent only to /api/auth, so no other API ever receives
 * it.
 */
@Component
public class RefreshCookies {

    static final String NAME = "refresh_token";
    static final String PATH = "/api/auth";

    private final AuthProperties properties;

    RefreshCookies(AuthProperties properties) {
        this.properties = properties;
    }

    ResponseCookie create(String value, Instant expiresAt, Instant now) {
        return base(value).maxAge(Duration.between(now, expiresAt)).build();
    }

    public ResponseCookie clear() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value).httpOnly(true).secure(properties.cookieSecure()).sameSite("Strict")
                .path(PATH);
    }
}
