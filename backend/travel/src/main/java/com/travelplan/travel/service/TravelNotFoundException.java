package com.travelplan.travel.service;

import java.util.UUID;

public class TravelNotFoundException extends RuntimeException {

    public TravelNotFoundException(UUID id) {
        super("Travel '" + id + "' was not found.");
    }
}
