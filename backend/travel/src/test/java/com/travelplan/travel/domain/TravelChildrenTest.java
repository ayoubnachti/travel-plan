package com.travelplan.travel.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TravelChildrenTest {

    private Travel createTravel() {
        return new Travel("Morocco Tour", "A tour across Morocco", LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7),
                20, new BigDecimal("499.00"), UUID.randomUUID());
    }

    @Test
    void destinationGetsAnIdAndKeepsItsTravelAndName() {
        Travel travel = createTravel();

        Destination destination = new Destination(travel, "Marrakech");

        assertThat(destination.getId()).isNotNull();
        assertThat(destination.getTravel()).isSameAs(travel);
        assertThat(destination.getName()).isEqualTo("Marrakech");
    }

    @Test
    void destinationCanUpdateItsName() {
        Destination destination = new Destination(createTravel(), "Marrakech");

        destination.updateName("Fes");

        assertThat(destination.getName()).isEqualTo("Fes");
    }

    @Test
    void activityGetsAnIdAndKeepsItsTravelAndDetails() {
        Travel travel = createTravel();

        Activity activity = new Activity(travel, "CULTURE", "Visit Bahia Palace");

        assertThat(activity.getId()).isNotNull();
        assertThat(activity.getTravel()).isSameAs(travel);
        assertThat(activity.getType()).isEqualTo("CULTURE");
        assertThat(activity.getName()).isEqualTo("Visit Bahia Palace");
    }

    @Test
    void activityCanUpdateItsTypeAndName() {
        Activity activity = new Activity(createTravel(), "CULTURE", "Old activity");

        activity.update("ADVENTURE", "Atlas Mountains hike");

        assertThat(activity.getType()).isEqualTo("ADVENTURE");
        assertThat(activity.getName()).isEqualTo("Atlas Mountains hike");
    }

    @Test
    void accommodationGetsAnIdAndKeepsItsTravelAndDetails() {
        Travel travel = createTravel();

        Accommodation accommodation = new Accommodation(travel, "HOTEL", "Riad Atlas");

        assertThat(accommodation.getId()).isNotNull();
        assertThat(accommodation.getTravel()).isSameAs(travel);
        assertThat(accommodation.getType()).isEqualTo("HOTEL");
        assertThat(accommodation.getName()).isEqualTo("Riad Atlas");
    }

    @Test
    void accommodationCanUpdateItsTypeAndName() {
        Accommodation accommodation = new Accommodation(createTravel(), "HOTEL", "Old hotel");

        accommodation.update("RIAD", "Riad Fes");

        assertThat(accommodation.getType()).isEqualTo("RIAD");
        assertThat(accommodation.getName()).isEqualTo("Riad Fes");
    }

    @Test
    void transportGetsAnIdAndKeepsItsTravelAndDetails() {
        Travel travel = createTravel();

        Transport transport = new Transport(travel, "BUS", "Airport transfer");

        assertThat(transport.getId()).isNotNull();
        assertThat(transport.getTravel()).isSameAs(travel);
        assertThat(transport.getType()).isEqualTo("BUS");
        assertThat(transport.getName()).isEqualTo("Airport transfer");
    }

    @Test
    void transportCanUpdateItsTypeAndName() {
        Transport transport = new Transport(createTravel(), "BUS", "Old transfer");

        transport.update("TRAIN", "Train to Casablanca");

        assertThat(transport.getType()).isEqualTo("TRAIN");
        assertThat(transport.getName()).isEqualTo("Train to Casablanca");
    }
}
