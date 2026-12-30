package com.travelplan.booking.booking;

/**
 * What {@code POST /api/bookings} answers (docs/contracts.md section 4): the
 * booking, and which of the three successes it is.
 */
public record Subscription(Booking booking, Result result) {

    public enum Result {
        /** 201 with a Location header: this request made the booking. */
        CREATED,
        /** 200: the same {@code paymentId} was sent again, the booking is confirmed. */
        RESENT,
        /** 202: payment did not answer, the booking stays {@code PENDING}. */
        PENDING
    }

    static Subscription created(Booking booking) {
        return new Subscription(booking, Result.CREATED);
    }
}
