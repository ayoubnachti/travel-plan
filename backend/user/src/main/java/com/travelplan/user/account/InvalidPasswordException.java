package com.travelplan.user.account;

/**
 * A password Bean Validation can't judge: BCrypt reads at most 72 bytes, and a
 * password of 72 characters or fewer can still be longer than that in UTF-8.
 * Answered with 400 (ADR-020).
 */
public class InvalidPasswordException extends RuntimeException {

    public InvalidPasswordException(String message) {
        super(message);
    }
}
