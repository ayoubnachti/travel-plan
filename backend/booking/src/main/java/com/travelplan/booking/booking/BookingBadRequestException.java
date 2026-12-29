package com.travelplan.booking.booking;

/** A request violates a documented input rule: 400 (ADR-020). */
public class BookingBadRequestException extends RuntimeException {
    public BookingBadRequestException(String message) {
        super(message);
    }
}
