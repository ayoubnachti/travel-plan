package com.travelplan.user.account;

import java.util.UUID;

/** Answered with 404 (ADR-020). */
public class UserNotFoundException extends RuntimeException {

    public UserNotFoundException(UUID id) {
        super("No user with id " + id + ".");
    }
}
