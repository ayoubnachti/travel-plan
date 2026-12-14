package com.travelplan.user.account;

/**
 * A request that is valid but clashes with the data or a rule: duplicate
 * username or email, own account, last ADMIN (ADR-015). Answered with 409
 * (ADR-020).
 */
public class UserConflictException extends RuntimeException {

    public UserConflictException(String message) {
        super(message);
    }
}
