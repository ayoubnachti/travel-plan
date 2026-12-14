package com.travelplan.booking.client;

/** The travel or user service answered 404. Answered with 404 (ADR-020). */
public class RemoteNotFoundException extends RuntimeException {

    public RemoteNotFoundException(String service, String id) {
        super("No " + service + " with id " + id + ".");
    }
}
