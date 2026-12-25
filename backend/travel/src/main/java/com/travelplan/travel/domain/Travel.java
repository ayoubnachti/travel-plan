package com.travelplan.travel.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "travels")
public class Travel {

    @Id
    private UUID id;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(name = "duration_days", insertable = false, updatable = false)
    private Integer durationDays;

    @Column(nullable = false)
    private int capacity;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    @Column(name = "manager_id", nullable = false)
    private UUID managerId;

    @Version
    @Column(nullable = false)
    private long version;

    @OneToMany(mappedBy = "travel", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Destination> destinations = new ArrayList<>();

    @OneToMany(mappedBy = "travel", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Activity> activities = new ArrayList<>();

    @OneToMany(mappedBy = "travel", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Accommodation> accommodations = new ArrayList<>();

    @OneToMany(mappedBy = "travel", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Transport> transports = new ArrayList<>();

    protected Travel() {
        // Required by JPA.
    }

    public Travel(String title, String description, LocalDate startDate, LocalDate endDate, int capacity,
            BigDecimal price, UUID managerId) {
        this.id = UUID.randomUUID();
        this.title = title;
        this.description = description;
        this.startDate = startDate;
        this.endDate = endDate;
        this.capacity = capacity;
        this.price = price;
        this.managerId = managerId;
    }

    public UUID getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public Integer getDurationDays() {
        return durationDays;
    }

    public int getCapacity() {
        return capacity;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public UUID getManagerId() {
        return managerId;
    }

    public long getVersion() {
        return version;
    }

    public List<Destination> getDestinations() {
        return Collections.unmodifiableList(destinations);
    }

    public List<Activity> getActivities() {
        return Collections.unmodifiableList(activities);
    }

    public List<Accommodation> getAccommodations() {
        return Collections.unmodifiableList(accommodations);
    }

    public List<Transport> getTransports() {
        return Collections.unmodifiableList(transports);
    }

    public void addDestination(String name) {
        destinations.add(new Destination(this, name));
    }

    public void removeDestination(Destination destination) {
        if (destinations.remove(destination)) {
            destination.detachFromTravel();
        }
    }

    public void addActivity(String type, String name) {
        activities.add(new Activity(this, type, name));
    }

    public void removeActivity(Activity activity) {
        if (activities.remove(activity)) {
            activity.detachFromTravel();
        }
    }

    public void addAccommodation(String type, String name) {
        accommodations.add(new Accommodation(this, type, name));
    }

    public void removeAccommodation(Accommodation accommodation) {
        if (accommodations.remove(accommodation)) {
            accommodation.detachFromTravel();
        }
    }

    public void addTransport(String type, String name) {
        transports.add(new Transport(this, type, name));
    }

    public void removeTransport(Transport transport) {
        if (transports.remove(transport)) {
            transport.detachFromTravel();
        }
    }

    public void update(String title, String description, LocalDate startDate, LocalDate endDate, int capacity,
            BigDecimal price, UUID managerId) {
        this.title = title;
        this.description = description;
        this.startDate = startDate;
        this.endDate = endDate;
        this.capacity = capacity;
        this.price = price;
        this.managerId = managerId;
    }
}
