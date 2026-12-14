package com.travelplan.booking.client;

/**
 * Another service didn't answer usefully (down, timeout, error status other
 * than 404). Answered with 503 (ADR-020).
 */
public class DependencyUnavailableException extends RuntimeException {

    private final String service;

    public DependencyUnavailableException(String service, Throwable cause) {
        super("The " + service + " service is not available right now. Try again in a few seconds.", cause);
        this.service = service;
    }

    public String getService() {
        return service;
    }
}
