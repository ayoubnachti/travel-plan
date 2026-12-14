package com.travelplan.travel.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "destinations")
public class Destination {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "travel_id", nullable = false)
    private Travel travel;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String name;

    protected Destination() {
        // Required by JPA.
    }

    public Destination(Travel travel, String name) {
        this.id = UUID.randomUUID();
        this.travel = travel;
        this.name = name;
    }

    public UUID getId() {
        return id;
    }

    public Travel getTravel() {
        return travel;
    }

    public String getName() {
        return name;
    }

    public void updateName(String name) {
        this.name = name;
    }

    void detachFromTravel() {
        this.travel = null;
    }

}
