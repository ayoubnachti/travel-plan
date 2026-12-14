package com.travelplan.travel.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "accommodations")
public class Accommodation extends TravelChild {

    protected Accommodation() {
        // Required by JPA.
    }

    public Accommodation(Travel travel, String type, String name) {
        super(travel, type, name);
    }
}