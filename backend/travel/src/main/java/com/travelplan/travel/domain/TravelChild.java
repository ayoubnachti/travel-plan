package com.travelplan.travel.domain;

import jakarta.persistence.Column;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import java.util.UUID;

@MappedSuperclass
public abstract class TravelChild {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "travel_id", nullable = false)
    private Travel travel;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String type;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String name;

    protected TravelChild() {
        // Required by JPA.
    }

    protected TravelChild(Travel travel, String type, String name) {
        this.id = UUID.randomUUID();
        this.travel = travel;
        this.type = type;
        this.name = name;
    }

    public UUID getId() {
        return id;
    }

    public Travel getTravel() {
        return travel;
    }

    public String getType() {
        return type;
    }

    public String getName() {
        return name;
    }

    public void update(String type, String name) {
        this.type = type;
        this.name = name;
    }

    void detachFromTravel() {
        this.travel = null;
    }
}