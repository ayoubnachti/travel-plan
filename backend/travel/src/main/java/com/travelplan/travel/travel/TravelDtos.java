package com.travelplan.travel.travel;

import com.travelplan.travel.domain.Travel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;

final class TravelDtos {

    private TravelDtos() {
    }

    record DestinationRequest(@NotBlank @Size(max = 255) String name) {
    }

    record ActivityRequest(@NotBlank @Size(max = 100) String type, @NotBlank @Size(max = 255) String name) {
    }

    record AccommodationRequest(@NotBlank @Size(max = 100) String type, @NotBlank @Size(max = 255) String name) {
    }

    record TransportRequest(@NotBlank @Size(max = 100) String type, @NotBlank @Size(max = 255) String name) {
    }

    record CreateTravelRequest(@NotBlank @Size(max = 255) String title, @Size(max = 5000) String description,
            @NotNull LocalDate startDate, @NotNull LocalDate endDate, @Positive int capacity,
            @NotNull @DecimalMin("0.00") @DecimalMax("100000.00") @Digits(integer = 6, fraction = 2) BigDecimal price,
            UUID managerId, @NotEmpty List<@Valid DestinationRequest> destinations,
            List<@Valid ActivityRequest> activities, List<@Valid AccommodationRequest> accommodations,
            List<@Valid TransportRequest> transports) {
    }

    record UpdateTravelRequest(@NotBlank @Size(max = 255) String title, @Size(max = 5000) String description,
            @NotNull LocalDate startDate, @NotNull LocalDate endDate, @Positive int capacity,
            @NotNull @DecimalMin("0.00") @DecimalMax("100000.00") @Digits(integer = 6, fraction = 2) BigDecimal price,
            @NotNull Long version, UUID managerId, @NotEmpty List<@Valid DestinationRequest> destinations,
            List<@Valid ActivityRequest> activities, List<@Valid AccommodationRequest> accommodations,
            List<@Valid TransportRequest> transports) {
    }

    /** Moves every travel of {@code fromManagerId} to {@code toManagerId}. */
    record ReassignRequest(@NotNull UUID fromManagerId, @NotNull UUID toManagerId) {
    }

    record ReassignResponse(int reassigned) {
    }

    record RepublishResponse(int published) {
    }

    record DestinationResponse(UUID id, String name) {
    }

    record ActivityResponse(UUID id, String type, String name) {
    }

    record AccommodationResponse(UUID id, String type, String name) {
    }

    record TransportResponse(UUID id, String type, String name) {
    }

    record TravelResponse(UUID id, String title, String description, LocalDate startDate, LocalDate endDate,
            Integer durationDays, int capacity, BigDecimal price, UUID managerId, long version,
            List<DestinationResponse> destinations, List<ActivityResponse> activities,
            List<AccommodationResponse> accommodations, List<TransportResponse> transports) {

        static TravelResponse of(Travel travel) {
            return of(travel, travel.getVersion());
        }

        static TravelResponse of(Travel travel, long version) {
            return new TravelResponse(travel.getId(), travel.getTitle(), travel.getDescription(), travel.getStartDate(),
                    travel.getEndDate(), travel.getDurationDays(), travel.getCapacity(), travel.getPrice(),
                    travel.getManagerId(), version,
                    travel.getDestinations().stream()
                            .map(destination -> new DestinationResponse(destination.getId(), destination.getName()))
                            .toList(),
                    travel.getActivities().stream()
                            .map(activity -> new ActivityResponse(activity.getId(), activity.getType(),
                                    activity.getName()))
                            .toList(),
                    travel.getAccommodations().stream()
                            .map(accommodation -> new AccommodationResponse(accommodation.getId(),
                                    accommodation.getType(), accommodation.getName()))
                            .toList(),
                    travel.getTransports().stream().map(transport -> new TransportResponse(transport.getId(),
                            transport.getType(), transport.getName())).toList());
        }
    }

    record TravelPageResponse(List<TravelResponse> content, int page, int size, long totalElements, int totalPages) {

        static TravelPageResponse of(Page<Travel> travels) {
            return new TravelPageResponse(travels.getContent().stream().map(TravelResponse::of).toList(),
                    travels.getNumber(), travels.getSize(), travels.getTotalElements(), travels.getTotalPages());
        }
    }
}
