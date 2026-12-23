package com.travelplan.travel.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TravelTest {

    private static final UUID MANAGER_ID = UUID.randomUUID();

    private Travel createTravel() {
        return new Travel("Morocco Tour", "A tour across Morocco", LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7),
                20, new BigDecimal("499.00"), MANAGER_ID);
    }

    @Test
    void newTravelGetsAnIdAndKeepsItsProvidedDetails() {
        Travel travel = createTravel();

        assertThat(travel.getId()).isNotNull();
        assertThat(travel.getTitle()).isEqualTo("Morocco Tour");
        assertThat(travel.getDescription()).isEqualTo("A tour across Morocco");
        assertThat(travel.getStartDate()).isEqualTo(LocalDate.of(2027, 5, 1));
        assertThat(travel.getEndDate()).isEqualTo(LocalDate.of(2027, 5, 7));
        assertThat(travel.getCapacity()).isEqualTo(20);
        assertThat(travel.getPrice()).isEqualByComparingTo("499.00");
        assertThat(travel.getManagerId()).isEqualTo(MANAGER_ID);
        assertThat(travel.getVersion()).isZero();
        assertThat(travel.getDurationDays()).isNull();

        assertThat(travel.getDestinations()).isEmpty();
        assertThat(travel.getActivities()).isEmpty();
        assertThat(travel.getAccommodations()).isEmpty();
        assertThat(travel.getTransports()).isEmpty();
    }

    @Test
    void updateChangesTravelDetailsAndManagerWithoutChangingItsIdentity() {
        Travel travel = createTravel();
        UUID id = travel.getId();
        UUID newManagerId = UUID.randomUUID();

        travel.update("Updated Tour", "Updated description", LocalDate.of(2027, 6, 1), LocalDate.of(2027, 6, 10), 30,
                new BigDecimal("600.25"), newManagerId);

        assertThat(travel.getId()).isEqualTo(id);
        assertThat(travel.getManagerId()).isEqualTo(newManagerId);
        assertThat(travel.getTitle()).isEqualTo("Updated Tour");
        assertThat(travel.getDescription()).isEqualTo("Updated description");
        assertThat(travel.getStartDate()).isEqualTo(LocalDate.of(2027, 6, 1));
        assertThat(travel.getEndDate()).isEqualTo(LocalDate.of(2027, 6, 10));
        assertThat(travel.getCapacity()).isEqualTo(30);
        assertThat(travel.getPrice()).isEqualByComparingTo("600.25");
    }

    @Test
    void addMethodsCreateChildrenLinkedToTheirTravel() {
        Travel travel = createTravel();

        travel.addDestination("Marrakech");
        travel.addActivity("CULTURE", "Visit Bahia Palace");
        travel.addAccommodation("HOTEL", "Riad Atlas");
        travel.addTransport("BUS", "Airport transfer");

        assertThat(travel.getDestinations()).singleElement().satisfies(destination -> {
            assertThat(destination.getName()).isEqualTo("Marrakech");
            assertThat(destination.getTravel()).isSameAs(travel);
        });

        assertThat(travel.getActivities()).singleElement().satisfies(activity -> {
            assertThat(activity.getType()).isEqualTo("CULTURE");
            assertThat(activity.getName()).isEqualTo("Visit Bahia Palace");
            assertThat(activity.getTravel()).isSameAs(travel);
        });

        assertThat(travel.getAccommodations()).singleElement().satisfies(accommodation -> {
            assertThat(accommodation.getType()).isEqualTo("HOTEL");
            assertThat(accommodation.getName()).isEqualTo("Riad Atlas");
            assertThat(accommodation.getTravel()).isSameAs(travel);
        });

        assertThat(travel.getTransports()).singleElement().satisfies(transport -> {
            assertThat(transport.getType()).isEqualTo("BUS");
            assertThat(transport.getName()).isEqualTo("Airport transfer");
            assertThat(transport.getTravel()).isSameAs(travel);
        });
    }

    @Test
    void removeMethodsRemoveChildrenFromTheirCollections() {
        Travel travel = createTravel();

        travel.addDestination("Marrakech");
        travel.addActivity("CULTURE", "Visit Bahia Palace");
        travel.addAccommodation("HOTEL", "Riad Atlas");
        travel.addTransport("BUS", "Airport transfer");

        Destination destination = travel.getDestinations().getFirst();
        Activity activity = travel.getActivities().getFirst();
        Accommodation accommodation = travel.getAccommodations().getFirst();
        Transport transport = travel.getTransports().getFirst();

        travel.removeDestination(destination);
        travel.removeActivity(activity);
        travel.removeAccommodation(accommodation);
        travel.removeTransport(transport);

        assertThat(travel.getDestinations()).isEmpty();
        assertThat(travel.getActivities()).isEmpty();
        assertThat(travel.getAccommodations()).isEmpty();
        assertThat(travel.getTransports()).isEmpty();
    }

    @Test
    void childCollectionsCannotBeModifiedDirectly() {
        Travel travel = createTravel();

        var destinations = travel.getDestinations();
        var activities = travel.getActivities();
        var accommodations = travel.getAccommodations();
        var transports = travel.getTransports();

        assertThatThrownBy(() -> destinations.add(null)).isInstanceOf(UnsupportedOperationException.class);

        assertThatThrownBy(() -> activities.add(null)).isInstanceOf(UnsupportedOperationException.class);

        assertThatThrownBy(() -> accommodations.add(null)).isInstanceOf(UnsupportedOperationException.class);

        assertThatThrownBy(() -> transports.add(null)).isInstanceOf(UnsupportedOperationException.class);
    }
}
