package com.travelplan.travel.travel;

import com.travelplan.travel.client.BookingApi;
import com.travelplan.travel.client.BookingApi.ActiveCount;
import com.travelplan.travel.client.DependencyUnavailableException;
import com.travelplan.travel.client.RemoteNotFoundException;
import com.travelplan.travel.client.UserApi;
import com.travelplan.travel.domain.Accommodation;
import com.travelplan.travel.domain.Activity;
import com.travelplan.travel.domain.Destination;
import com.travelplan.travel.domain.Travel;
import com.travelplan.travel.domain.Transport;
import com.travelplan.travel.repository.TravelRepository;
import com.travelplan.travel.service.TravelAccessDeniedException;
import com.travelplan.travel.service.TravelConflictException;
import com.travelplan.travel.service.TravelNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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

    private final BookingApi bookingApi;

    public TravelService(TravelRepository travelRepository, EntityManager entityManager,
            OutboxEventService outboxEventService, UserApi userApi, BookingApi bookingApi) {
        this.travelRepository = travelRepository;
        this.entityManager = entityManager;
        this.outboxEventService = outboxEventService;
        this.userApi = userApi;
        this.bookingApi = bookingApi;
    }

    public TravelDtos.TravelResponse create(TravelDtos.CreateTravelRequest request, UUID authenticatedUserId,
            String role) {

        validateDates(request.startDate(), request.endDate());
        UUID managerId = managerForCreate(request.managerId(), authenticatedUserId, role);

        Travel travel = new Travel(request.title(), request.description(), request.startDate(), request.endDate(),
                request.capacity(), request.price(), managerId);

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
        outboxEventService.recordTravelSaved(saved);

        return TravelDtos.TravelResponse.of(saved);
    }

    @Transactional(readOnly = true)
    public List<TravelDtos.TravelResponse> findAll(UUID managerId, UUID authenticatedUserId, String role) {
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

    @Transactional(readOnly = true)
    public TravelDtos.TravelPageResponse findUpcoming(int page, int size) {
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Order.asc("startDate"), Sort.Order.asc("id")));
        return TravelDtos.TravelPageResponse
                .of(travelRepository.findAllByStartDateGreaterThanEqual(LocalDate.now(ZoneOffset.UTC), pageable));
    }

    /**
     * 404, then 403, then ask booking, then 409 when the travel has an active
     * booking, then the outbox event and the delete (docs/contracts.md section 3).
     * Nothing is written before booking's answer, and an unknown answer is a 503:
     * the travel is never deleted without a known count of 0.
     * <p>
     * Known race, accepted: a subscribe between the answer and the delete is
     * cancelled by booking's {@code travel.deleted} reader (docs/travel-api.md).
     * The class-level transaction keeps a database connection during the call (at
     * most about 3 s: 1 s connect, 2 s read), but no row is locked or written.
     */
    public void delete(UUID id, UUID authenticatedUserId, String role) {
        Travel travel = getTravel(id);
        requireCanManage(travel, authenticatedUserId, role);
        requireNoActiveBookings(id);

        outboxEventService.recordTravelDeleted(travel);

        travelRepository.delete(travel);
    }

    public TravelDtos.TravelResponse update(UUID id, TravelDtos.UpdateTravelRequest request, UUID authenticatedUserId,
            String role) {

        validateDates(request.startDate(), request.endDate());

        Travel travel = getTravel(id);
        requireCanManage(travel, authenticatedUserId, role);

        if (request.version() != travel.getVersion()) {
            throw new TravelConflictException(
                    "Travel was modified by another request. Please reload it and try again.");
        }

        UUID managerId = managerForUpdate(request.managerId(), travel, authenticatedUserId, role);
        boolean scalarFieldsChanged = scalarFieldsChanged(travel, request, managerId);

        travel.update(request.title(), request.description(), request.startDate(), request.endDate(),
                request.capacity(), request.price(), managerId);

        replaceDestinations(travel, request.destinations());
        replaceActivities(travel, request.activities());
        replaceAccommodations(travel, request.accommodations());
        replaceTransports(travel, request.transports());

        // Child-only updates need a version increment; anticipate the forced increment
        // for the response.
        long responseVersion = travel.getVersion() + (scalarFieldsChanged ? 0 : 1);
        try {
            if (!scalarFieldsChanged) {
                entityManager.lock(travel, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
            }
            travelRepository.saveAndFlush(travel);
            entityManager.refresh(travel);
        } catch (ObjectOptimisticLockingFailureException _) {
            throw new TravelConflictException(
                    "Travel was modified by another request. Please reload it and try again.");
        }

        if (scalarFieldsChanged) {
            responseVersion = travel.getVersion();
        }
        outboxEventService.recordTravelSaved(travel, responseVersion);

        return TravelDtos.TravelResponse.of(travel, responseVersion);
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
        List<UUID> travelIds = travelRepository.findAllByManagerId(request.fromManagerId()).stream().map(Travel::getId)
                .toList();
        int reassigned = travelRepository.reassignManager(request.fromManagerId(), request.toManagerId());
        if (reassigned != travelIds.size()) {
            throw new IllegalStateException("Travel ownership changed while reassigning travels.");
        }
        for (UUID travelId : travelIds) {
            outboxEventService.recordTravelSaved(getTravel(travelId));
        }
        return new TravelDtos.ReassignResponse(reassigned);
    }

    public TravelDtos.RepublishResponse republish() {
        List<Travel> travels = travelRepository.findAll();
        travels.forEach(outboxEventService::recordTravelSaved);
        return new TravelDtos.RepublishResponse(travels.size());
    }

    private UUID managerForCreate(UUID requestedManagerId, UUID authenticatedUserId, String role) {
        if ("TRAVEL_MANAGER".equals(role)) {
            if (requestedManagerId != null && !requestedManagerId.equals(authenticatedUserId)) {
                throw new TravelAccessDeniedException("A travel manager can only assign travels to themselves.");
            }
            return authenticatedUserId;
        }
        if (!"ADMIN".equals(role)) {
            throw new TravelAccessDeniedException("You don't have access to manage travels.");
        }
        if (requestedManagerId == null) {
            throw new IllegalArgumentException("managerId is required for ADMIN.");
        }
        requireTravelManager(requestedManagerId);
        return requestedManagerId;
    }

    private UUID managerForUpdate(UUID requestedManagerId, Travel travel, UUID authenticatedUserId, String role) {
        if ("TRAVEL_MANAGER".equals(role)) {
            if (requestedManagerId != null && !requestedManagerId.equals(authenticatedUserId)) {
                throw new TravelAccessDeniedException("A travel manager can only assign travels to themselves.");
            }
            return authenticatedUserId;
        }
        if (!"ADMIN".equals(role)) {
            throw new TravelAccessDeniedException("You don't have access to manage travels.");
        }
        if (requestedManagerId == null) {
            throw new IllegalArgumentException("managerId is required for ADMIN.");
        }
        if (!requestedManagerId.equals(travel.getManagerId())) {
            requireTravelManager(requestedManagerId);
        }
        return requestedManagerId;
    }

    private void requireCanManage(Travel travel, UUID authenticatedUserId, String role) {
        if ("ADMIN".equals(role)) {
            return;
        }
        if ("TRAVEL_MANAGER".equals(role) && travel.getManagerId().equals(authenticatedUserId)) {
            return;
        }
        throw new TravelAccessDeniedException("You don't have access to this travel.");
    }

    private boolean scalarFieldsChanged(Travel travel, TravelDtos.UpdateTravelRequest request, UUID managerId) {
        return !Objects.equals(travel.getTitle(), request.title())
                || !Objects.equals(travel.getDescription(), request.description())
                || !Objects.equals(travel.getStartDate(), request.startDate())
                || !Objects.equals(travel.getEndDate(), request.endDate()) || travel.getCapacity() != request.capacity()
                || travel.getPrice().compareTo(request.price()) != 0
                || !Objects.equals(travel.getManagerId(), managerId);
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

    private void requireNoActiveBookings(UUID travelId) {
        ActiveCount answer;
        try {
            answer = bookingApi.active(travelId);
        } catch (RemoteNotFoundException e) {
            // Booking answers 0 for an unknown travel, so a 404 means the route is
            // missing (an old booking image): the count is unknown.
            throw new DependencyUnavailableException("booking", e);
        }
        if (answer == null || answer.active() == null) {
            throw new DependencyUnavailableException("booking", null);
        }
        if (answer.active() > 0) {
            throw new TravelConflictException("This travel has active bookings. Remove them before deleting it.");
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
