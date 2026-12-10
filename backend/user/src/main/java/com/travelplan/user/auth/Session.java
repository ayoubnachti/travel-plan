package com.travelplan.user.auth;

import com.travelplan.user.token.AccessToken;
import java.time.Instant;

/**
 * Result of a login or refresh: the access token, and the raw refresh token for
 * the cookie.
 */
public record Session(AccessToken accessToken, String refreshToken, Instant refreshTokenExpiresAt) {
}
