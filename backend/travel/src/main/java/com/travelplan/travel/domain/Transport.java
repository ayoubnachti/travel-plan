package com.travelplan.travel.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "transports")
public class Transport extends TravelChild {

    protected Transport() {
        // Required by JPA.
    }

    public Transport(Travel travel, String type, String name) {
        super(travel, type, name);
    }
}