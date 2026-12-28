package com.travelplan.booking.booking;

/**
 * Not the owner, or not allowed to do this: 403. Our own exception, because
 * Spring's AccessDeniedException thrown from a controller or service would
 * reach the generic handler and become a 500.
 */
public class BookingForbiddenException extends RuntimeException {

    public BookingForbiddenException(String message) {
        super(message);
    }
}
