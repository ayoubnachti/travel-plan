package com.travelplan.travel.service;

public class TravelAccessDeniedException extends RuntimeException {

    public TravelAccessDeniedException(String message) {
        super(message);
    }
}
