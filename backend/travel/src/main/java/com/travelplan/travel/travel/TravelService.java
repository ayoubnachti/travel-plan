package com.travelplan.travel.travel;

import com.travelplan.travel.client.UserApi;
import com.travelplan.travel.domain.Accommodation;
import com.travelplan.travel.domain.Activity;
import com.travelplan.travel.domain.Destination;
import com.travelplan.travel.domain.Travel;
import com.travelplan.travel.domain.Transport;
import com.travelplan.travel.repository.TravelRepository;
import com.travelplan.travel.service.TravelConflictException;
import com.travelplan.travel.service.TravelNotFoundException;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.travelplan.travel.messaging.outbox.OutboxEventService;

@Service
@Transactional
public class TravelService {

    private final TravelRepository travelRepository;
    private final EntityManager entityManager;

    private final OutboxEventService outboxEventService;

    private final UserApi userApi;

    public TravelService(TravelRepository travelRepository, EntityManager entityManager,
            OutboxEventService outboxEventService, UserApi userApi) {
        this.travelRepository = travelRepository;
        this.entityManager = entityManager;
        this.outboxEventService = outboxEventService;
        this.userApi = userApi;
    }

    public TravelDtos.TravelResponse create(TravelDtos.CreateTravelRequest request) {

        validateDates(request.startDate(), request.endDate());
        requireTravelManager(request.managerId());

        Travel travel = new Travel(request.title(), request.description(), request.startDate(), request.endDate(),
                request.capacity(), request.managerId());

        request.destinations().forEach(destination -> travel.addDestination(destination.name()));

        if (request.activities() != null) {
            request.activities().forEach(activity -> travel.addActivity(activity.type(), activity.name()));
        }

        if (request.accommodations() != null) {
            request.accommodations()
                    .forEach(accommodation -> travel.addAccommodation(accommodation.type(), accommodation.name()));
        }

        if (request.transports() != null) {
            request.transports().forEach(transport -> travel.addTransport(transport.type(), transport.name()));
        }

        Travel saved = travelRepository.saveAndFlush(travel);
        entityManager.refresh(saved);

        return TravelDtos.TravelResponse.of(saved);
    }

    @Transactional(readOnly = true)
    public List<TravelDtos.TravelResponse> findAll(UUID managerId) {
        List<Travel> travels = managerId == null
                ? travelRepository.findAll()
                : travelRepository.findAllByManagerId(managerId);

        return travels.stream().map(TravelDtos.TravelResponse::of).toList();
    }

    @Transactional(readOnly = true)
    public TravelDtos.TravelResponse findById(UUID id) {
        Travel travel = getTravel(id);
        return TravelDtos.TravelResponse.of(travel);
    }

    public void delete(UUID id) {
        Travel travel = getTravel(id);

        outboxEventService.recordTravelDeleted(travel);

        travelRepository.delete(travel);
    }

    public TravelDtos.TravelResponse update(UUID id, TravelDtos.UpdateTravelRequest request) {

        validateDates(request.startDate(), request.endDate());

        Travel travel = getTravel(id);

        if (request.version() != travel.getVersion()) {
            throw new TravelConflictException(
                    "Travel was modified by another request. Please reload it and try again.");
        }

        // Only a new manager is checked: user already refuses to demote or delete a
        // manager who still has travels, so the current one stays valid.
        if (!request.managerId().equals(travel.getManagerId())) {
            requireTravelManager(request.managerId());
        }

        travel.update(request.title(), request.description(), request.startDate(), request.endDate(),
                request.capacity(), request.managerId());

        replaceDestinations(travel, request.destinations());
        replaceActivities(travel, request.activities());
        replaceAccommodations(travel, request.accommodations());
        replaceTransports(travel, request.transports());

        try {
            travelRepository.saveAndFlush(travel);
            entityManager.refresh(travel);
        } catch (ObjectOptimisticLockingFailureException _) {
            throw new TravelConflictException(
                    "Travel was modified by another request. Please reload it and try again.");
        }

        return TravelDtos.TravelResponse.of(travel);
    }

    /**
     * Moves every travel of one manager to another (TP-16). The source isn't
     * checked: it may be a user who no longer exists. The target must be a
     * TRAVEL_MANAGER.
     */
    public TravelDtos.ReassignResponse reassign(TravelDtos.ReassignRequest request) {
        if (request.fromManagerId().equals(request.toManagerId())) {
            throw new IllegalArgumentException("fromManagerId and toManagerId must be different.");
        }
        requireTravelManager(request.toManagerId());
        return new TravelDtos.ReassignResponse(
                travelRepository.reassignManager(request.fromManagerId(), request.toManagerId()));
    }

    /**
     * Asks the user service (ADR-015). Unknown user → 404, user down → 503 (both
     * thrown by the client), any other role → 409.
     */
    private void requireTravelManager(UUID userId) {
        if (!userApi.get(userId).isTravelManager()) {
            throw new TravelConflictException("User '" + userId + "' is not a TRAVEL_MANAGER.");
        }
    }

    private Travel getTravel(UUID id) {
        return travelRepository.findById(id).orElseThrow(() -> new TravelNotFoundException(id));
    }

    private void validateDates(LocalDate startDate, LocalDate endDate) {
        if (endDate.isBefore(startDate)) {
            throw new IllegalArgumentException("End date must be on or after start date.");
        }
    }

    private void replaceDestinations(Travel travel, List<TravelDtos.DestinationRequest> requests) {

        for (Destination destination : new ArrayList<>(travel.getDestinations())) {
            travel.removeDestination(destination);
        }

        requests.forEach(destination -> travel.addDestination(destination.name()));
    }

    private void replaceActivities(Travel travel, List<TravelDtos.ActivityRequest> requests) {

        for (Activity activity : new ArrayList<>(travel.getActivities())) {
            travel.removeActivity(activity);
        }

        if (requests != null) {
            requests.forEach(activity -> travel.addActivity(activity.type(), activity.name()));
        }
    }

    private void replaceAccommodations(Travel travel, List<TravelDtos.AccommodationRequest> requests) {

        for (Accommodation accommodation : new ArrayList<>(travel.getAccommodations())) {
            travel.removeAccommodation(accommodation);
        }

        if (requests != null) {
            requests.forEach(accommodation -> travel.addAccommodation(accommodation.type(), accommodation.name()));
        }
    }

    private void replaceTransports(Travel travel, List<TravelDtos.TransportRequest> requests) {

        for (Transport transport : new ArrayList<>(travel.getTransports())) {
            travel.removeTransport(transport);
        }

        if (requests != null) {
            requests.forEach(transport -> travel.addTransport(transport.type(), transport.name()));
        }
    }
}
