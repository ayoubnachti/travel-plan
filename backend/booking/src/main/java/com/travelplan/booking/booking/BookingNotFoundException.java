package com.travelplan.booking.booking;

import java.util.UUID;

/** Answered with 404 (ADR-020). */
public class BookingNotFoundException extends RuntimeException {

    public BookingNotFoundException(UUID id) {
        super("No booking with id " + id + ".");
    }
}
