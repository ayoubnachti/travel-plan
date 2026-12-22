package com.travelplan.booking.booking;

import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Who sends the request: the token's {@code sub} (the user id) and its
 * {@code role} claim. SecurityConfig checks the route's minimum role; the
 * service checks the ownership with this.
 */
public record Caller(UUID id, String role) {

    public static Caller of(Jwt token) {
        return new Caller(UUID.fromString(token.getSubject()), token.getClaimAsString("role"));
    }

    public boolean isAdmin() {
        return "ADMIN".equals(role);
    }

    /** A TRAVELER manages no travel, so only their own bookings are theirs. */
    public boolean isTravelerOnly() {
        return "TRAVELER".equals(role);
    }
}
