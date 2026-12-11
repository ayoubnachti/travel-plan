package com.travelplan.user.auth;

/** Missing, unknown, expired, revoked or reused refresh token. */
public class InvalidRefreshTokenException extends RuntimeException {

    public InvalidRefreshTokenException() {
        super("The session has expired. Please log in again.");
    }
}
