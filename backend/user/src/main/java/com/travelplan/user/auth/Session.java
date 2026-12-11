package com.travelplan.user.auth;

import com.travelplan.user.token.AccessToken;
import java.time.Instant;

/**
 * Result of a login or refresh: the access token, and the raw refresh token for
 * the cookie. {@code issuedAt} is the one "now" used for both lifetimes, so the
 * response shows exactly 900 s and 7 days.
 */
public record Session(AccessToken accessToken, String refreshToken, Instant refreshTokenExpiresAt, Instant issuedAt) {
}
