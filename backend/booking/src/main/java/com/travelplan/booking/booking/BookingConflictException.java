package com.travelplan.booking.booking;

/**
 * The booking can't be made in the current state (travel full or started,
 * already booked, not a TRAVELER). Answered with 409 (ADR-020).
 */
public class BookingConflictException extends RuntimeException {

    public BookingConflictException(String message) {
        super(message);
    }
}
