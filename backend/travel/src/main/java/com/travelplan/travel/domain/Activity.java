package com.travelplan.travel.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "activities")
public class Activity extends TravelChild {

    protected Activity() {
        // Required by JPA.
    }

    public Activity(Travel travel, String type, String name) {
        super(travel, type, name);
    }
}