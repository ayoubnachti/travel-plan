package com.travelplan.booking.booking;

/**
 * Where a booking is (docs/contracts.md section 4). {@code PENDING} and
 * {@code CONFIRMED} are active: they take a place.
 */
public enum BookingStatus {
    /** The payment's result is not known yet. */
    PENDING, CONFIRMED, CANCELLED
}
