package com.travelplan.user.auth;

/**
 * Wrong username or password. One message for both, so usernames can't be
 * probed.
 */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException() {
        super("Invalid username or password.");
    }
}
