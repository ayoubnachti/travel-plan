package com.travelplan.travel.travel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelplan.travel.client.DependencyUnavailableException;
import com.travelplan.travel.client.RemoteNotFoundException;
import com.travelplan.travel.client.BookingApi;
import com.travelplan.travel.client.BookingApi.ActiveCount;
import com.travelplan.travel.client.DependencyUnavailableException;
import com.travelplan.travel.client.RemoteNotFoundException;
import com.travelplan.travel.client.UserApi;
import com.travelplan.travel.client.UserApi.UserInfo;
import com.travelplan.travel.domain.Travel;
import com.travelplan.travel.repository.TravelRepository;
import com.travelplan.travel.service.TravelAccessDeniedException;
import com.travelplan.travel.service.TravelConflictException;
import com.travelplan.travel.service.TravelNotFoundException;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import com.travelplan.travel.messaging.outbox.OutboxEventService;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class TravelServiceTest {

    @Mock
    private OutboxEventService outboxEventService;

    @Mock
    private TravelRepository travelRepository;

    @Mock
    private EntityManager entityManager;

    @Mock
    private UserApi userApi;

    @Mock
    private BookingApi bookingApi;

    @InjectMocks
    private TravelService travelService;

    private UUID managerId;
    private UUID travelId;
    private Travel travel;

    @BeforeEach
    void setUp() {
        managerId = UUID.randomUUID();
        travel = new Travel("Morocco Tour", "A trip around Morocco", LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7),
                20, new BigDecimal("499.00"), managerId);
        travelId = travel.getId();
    }

    @Test
    void createSavesTravelWithManagerAndChildren() {
        when(userApi.get(managerId)).thenReturn(manager(managerId));
        when(travelRepository.saveAndFlush(any(Travel.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var request = new TravelDtos.CreateTravelRequest("Morocco Tour", "A trip around Morocco",
                LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7), 20, new BigDecimal("499.00"), managerId,
                List.of(new TravelDtos.DestinationRequest("Marrakech")),
                List.of(new TravelDtos.ActivityRequest("CULTURE", "Museum visit")), null, null);

        var response = travelService.create(request, UUID.randomUUID(), "ADMIN");

        assertThat(response.id()).isNotNull();
        assertThat(response.managerId()).isEqualTo(managerId);
        assertThat(response.price()).isEqualByComparingTo("499.00");
        assertThat(response.destinations()).hasSize(1);
        assertThat(response.activities()).hasSize(1);

        verify(travelRepository).saveAndFlush(any(Travel.class));
        verify(entityManager).refresh(any(Travel.class));
        verify(outboxEventService).recordTravelSaved(any(Travel.class));
    }

    @Test
    void findByIdReturnsTravel() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));

        var response = travelService.findById(travelId);

        assertThat(response.id()).isEqualTo(travelId);
        assertThat(response.title()).isEqualTo("Morocco Tour");
        assertThat(response.managerId()).isEqualTo(managerId);
    }

    @Test
    void findByIdThrowsWhenTravelDoesNotExist() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> travelService.findById(travelId)).isInstanceOf(TravelNotFoundException.class);
    }

    @Test
    void findAllReturnsTravelsForManager() {
        when(travelRepository.findAllByManagerId(managerId)).thenReturn(List.of(travel));

        var responses = travelService.findAll(managerId, UUID.randomUUID(), "ADMIN");

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).managerId()).isEqualTo(managerId);
    }

    @Test
    void managerWithoutFilterSeesAllTravels() {
        Travel anotherTravel = new Travel("Another tour", null, LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7), 10,
                new BigDecimal("100.00"), UUID.randomUUID());

        when(travelRepository.findAll()).thenReturn(List.of(travel, anotherTravel));

        var responses = travelService.findAll(null, managerId, "TRAVEL_MANAGER");

        assertThat(responses).hasSize(2);
        verify(travelRepository).findAll();
        verify(travelRepository, never()).findAllByManagerId(any());
    }

    @Test
    void managerCanFilterTravelsByAnotherManager() {
        UUID anotherManagerId = UUID.randomUUID();
        when(travelRepository.findAllByManagerId(anotherManagerId)).thenReturn(List.of(travel));

        var responses = travelService.findAll(anotherManagerId, managerId, "TRAVEL_MANAGER");

        assertThat(responses).hasSize(1);
        verify(travelRepository).findAllByManagerId(anotherManagerId);
        verify(travelRepository, never()).findAll();
    }

    @Test
    void upcomingReturnsPagedTravelsAndOrdersByDateThenId() {
        when(travelRepository.findAllByStartDateGreaterThanEqual(any(LocalDate.class), any()))
                .thenReturn(new PageImpl<>(List.of(travel), PageRequest.of(0, 10), 1));

        var response = travelService.findUpcoming(0, 10);

        assertThat(response.content()).extracting(TravelDtos.TravelResponse::id).containsExactly(travelId);
        assertThat(response.page()).isZero();
        assertThat(response.size()).isEqualTo(10);
        assertThat(response.totalElements()).isEqualTo(1);
        verify(travelRepository).findAllByStartDateGreaterThanEqual(any(LocalDate.class), any());
    }

    @Test
    void updateChangesTravelAndReplacesChildrenAndManager() {
        travel.addDestination("Old destination");

        UUID newManagerId = UUID.randomUUID();

        when(userApi.get(newManagerId)).thenReturn(manager(newManagerId));
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(travelRepository.saveAndFlush(any(Travel.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var request = new TravelDtos.UpdateTravelRequest("Updated Morocco Tour", "Updated description",
                LocalDate.of(2027, 6, 1), LocalDate.of(2027, 6, 10), 30, new BigDecimal("650.25"), travel.getVersion(),
                newManagerId, List.of(new TravelDtos.DestinationRequest("Casablanca")),
                List.of(new TravelDtos.ActivityRequest("SPORT", "Surfing")), null, null);

        var response = travelService.update(travelId, request, UUID.randomUUID(), "ADMIN");

        assertThat(response.title()).isEqualTo("Updated Morocco Tour");
        assertThat(response.capacity()).isEqualTo(30);
        assertThat(response.price()).isEqualByComparingTo("650.25");
        assertThat(response.managerId()).isEqualTo(newManagerId);
        assertThat(response.destinations()).extracting(TravelDtos.DestinationResponse::name)
                .containsExactly("Casablanca");
        assertThat(response.activities()).hasSize(1);

        verify(entityManager).refresh(travel);
        verify(outboxEventService).recordTravelSaved(travel, response.version());
    }

    @Test
    void updateRejectsStaleVersion() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));

        var request = new TravelDtos.UpdateTravelRequest("Updated Tour", "Description", LocalDate.of(2027, 6, 1),
                LocalDate.of(2027, 6, 10), 30, new BigDecimal("499.00"), travel.getVersion() + 1, null,
                List.of(new TravelDtos.DestinationRequest("Casablanca")), null, null, null);

        assertThatThrownBy(() -> travelService.update(travelId, request, managerId, "TRAVEL_MANAGER"))
                .isInstanceOf(TravelConflictException.class);
    }

    @Test
    void managerCannotUpdateAnotherManagersTravel() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));

        var request = new TravelDtos.UpdateTravelRequest("Updated Tour", "Description", LocalDate.of(2027, 6, 1),
                LocalDate.of(2027, 6, 10), 30, new BigDecimal("650.25"), travel.getVersion(), null,
                List.of(new TravelDtos.DestinationRequest("Casablanca")), null, null, null);

        assertThatThrownBy(() -> travelService.update(travelId, request, UUID.randomUUID(), "TRAVEL_MANAGER"))
                .isInstanceOf(TravelAccessDeniedException.class);

        verify(travelRepository, never()).saveAndFlush(any(Travel.class));
        verifyNoInteractions(outboxEventService);
    }

    @Test
    void managerCannotReassignOwnTravelToAnotherManager() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));

        var request = new TravelDtos.UpdateTravelRequest("Updated Tour", "Description", LocalDate.of(2027, 6, 1),
                LocalDate.of(2027, 6, 10), 30, new BigDecimal("650.25"), travel.getVersion(), UUID.randomUUID(),
                List.of(new TravelDtos.DestinationRequest("Casablanca")), null, null, null);

        assertThatThrownBy(() -> travelService.update(travelId, request, managerId, "TRAVEL_MANAGER"))
                .isInstanceOf(TravelAccessDeniedException.class);

        verify(travelRepository, never()).saveAndFlush(any(Travel.class));
        verifyNoInteractions(outboxEventService);
    }

    @Test
    void createRejectsInvalidDateRange() {
        var request = new TravelDtos.CreateTravelRequest("Invalid Tour", "Description", LocalDate.of(2027, 5, 10),
                LocalDate.of(2027, 5, 1), 20, new BigDecimal("100.00"), managerId,
                List.of(new TravelDtos.DestinationRequest("Marrakech")), null, null, null);

        assertThatThrownBy(() -> travelService.create(request, UUID.randomUUID(), "ADMIN"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void managerCreatesTravelWithAuthenticatedIdentityWhenManagerIdIsOmitted() {
        when(travelRepository.saveAndFlush(any(Travel.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var request = createRequest(null);

        var response = travelService.create(request, managerId, "TRAVEL_MANAGER");

        assertThat(response.managerId()).isEqualTo(managerId);
        verifyNoInteractions(userApi);
        verify(outboxEventService).recordTravelSaved(any(Travel.class));
    }

    @Test
    void managerCannotCreateTravelForAnotherManager() {
        var request = createRequest(UUID.randomUUID());

        assertThatThrownBy(() -> travelService.create(request, managerId, "TRAVEL_MANAGER"))
                .isInstanceOf(TravelAccessDeniedException.class);
        verify(travelRepository, never()).saveAndFlush(any(Travel.class));
    }

    @Test
    void deleteAsksBookingThenRecordsTheEventThenDeletes() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(bookingApi.active(travelId)).thenReturn(new ActiveCount(0));

        travelService.delete(travelId, UUID.randomUUID(), "ADMIN");

        var order = inOrder(bookingApi, outboxEventService, travelRepository);
        order.verify(bookingApi).active(travelId);
        order.verify(outboxEventService).recordTravelDeleted(travel);
        order.verify(travelRepository).delete(travel);
    }

    @Test
    void ownerManagerCanDeleteWithoutActiveBookings() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(bookingApi.active(travelId)).thenReturn(new ActiveCount(0));

        travelService.delete(travelId, managerId, "TRAVEL_MANAGER");

        verify(travelRepository).delete(travel);
    }

    @Test
    void deleteWithAnActiveBookingIs409AndWritesNothing() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(bookingApi.active(travelId)).thenReturn(new ActiveCount(1));

        assertThatThrownBy(() -> travelService.delete(travelId, UUID.randomUUID(), "ADMIN"))
                .isInstanceOf(TravelConflictException.class)
                .hasMessage("This travel has active bookings. Remove them before deleting it.");

        verifyNoInteractions(outboxEventService);
        verify(travelRepository, never()).delete(any(Travel.class));
    }

    @Test
    void deleteWhenBookingDoesNotAnswerIs503AndWritesNothing() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(bookingApi.active(travelId)).thenThrow(new DependencyUnavailableException("booking", null));

        assertThatThrownBy(() -> travelService.delete(travelId, UUID.randomUUID(), "ADMIN"))
                .isInstanceOf(DependencyUnavailableException.class);

        verifyNoInteractions(outboxEventService);
        verify(travelRepository, never()).delete(any(Travel.class));
    }

    /**
     * Booking answers 0 for an unknown travel: its 404 means the count is unknown,
     * so 503.
     */
    @Test
    void deleteWhenBookingAnswers404Is503AndWritesNothing() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(bookingApi.active(travelId)).thenThrow(new RemoteNotFoundException("booking", "active"));

        assertThatThrownBy(() -> travelService.delete(travelId, UUID.randomUUID(), "ADMIN"))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageStartingWith("The booking service is not available");

        verifyNoInteractions(outboxEventService);
        verify(travelRepository, never()).delete(any(Travel.class));
    }

    /**
     * An empty body (null) or an answer without "active": unknown, never read as 0.
     */
    @ParameterizedTest
    @NullSource
    @MethodSource("answersWithoutActive")
    void deleteWithoutAKnownCountIs503AndWritesNothing(ActiveCount answer) {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(bookingApi.active(travelId)).thenReturn(answer);

        assertThatThrownBy(() -> travelService.delete(travelId, UUID.randomUUID(), "ADMIN"))
                .isInstanceOf(DependencyUnavailableException.class);

        verifyNoInteractions(outboxEventService);
        verify(travelRepository, never()).delete(any(Travel.class));
    }

    static java.util.stream.Stream<ActiveCount> answersWithoutActive() {
        return java.util.stream.Stream.of(new ActiveCount(null));
    }

    @Test
    void deleteThrowsWhenTravelDoesNotExist() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> travelService.delete(travelId, UUID.randomUUID(), "ADMIN"))
                .isInstanceOf(TravelNotFoundException.class);

        verifyNoInteractions(outboxEventService, bookingApi);
    }

    @Test
    void managerCannotDeleteAnotherManagersTravel() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));

        assertThatThrownBy(() -> travelService.delete(travelId, UUID.randomUUID(), "TRAVEL_MANAGER"))
                .isInstanceOf(TravelAccessDeniedException.class);
        verifyNoInteractions(outboxEventService, bookingApi);
        verify(travelRepository, never()).delete(any(Travel.class));
    }

    @Test
    void republishQueuesOneSavedEventForEveryTravel() {
        Travel anotherTravel = new Travel("Other tour", null, LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7), 10,
                new BigDecimal("125.00"), UUID.randomUUID());
        when(travelRepository.findAll()).thenReturn(List.of(travel, anotherTravel));

        var response = travelService.republish();

        assertThat(response.published()).isEqualTo(2);
        verify(outboxEventService, org.mockito.Mockito.times(2)).recordTravelSaved(any(Travel.class));
    }

    // --- TP-16: the manager must be a TRAVEL_MANAGER (ADR-015)

    @Test
    void createWithUserWhoIsNotAManagerIs409() {
        when(userApi.get(managerId)).thenReturn(new UserInfo(managerId, "ADMIN"));
        var request = createRequest(managerId);

        assertThatThrownBy(() -> travelService.create(request, UUID.randomUUID(), "ADMIN"))
                .isInstanceOf(TravelConflictException.class).hasMessageContaining("is not a TRAVEL_MANAGER");
        verify(travelRepository, never()).saveAndFlush(any(Travel.class));
    }

    @Test
    void createWithUnknownManagerIs404() {
        when(userApi.get(managerId)).thenThrow(new RemoteNotFoundException("user", managerId.toString()));
        var request = createRequest(managerId);

        assertThatThrownBy(() -> travelService.create(request, UUID.randomUUID(), "ADMIN"))
                .isInstanceOf(RemoteNotFoundException.class);
        verify(travelRepository, never()).saveAndFlush(any(Travel.class));
    }

    @Test
    void createWhileUserIsDownIs503() {
        when(userApi.get(managerId)).thenThrow(new DependencyUnavailableException("user", null));
        var request = createRequest(managerId);

        assertThatThrownBy(() -> travelService.create(request, UUID.randomUUID(), "ADMIN"))
                .isInstanceOf(DependencyUnavailableException.class);
        verify(travelRepository, never()).saveAndFlush(any(Travel.class));
    }

    @Test
    void updateKeepingTheSameManagerDoesNotAskUser() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(travelRepository.saveAndFlush(any(Travel.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var request = new TravelDtos.UpdateTravelRequest("Renamed", null, LocalDate.of(2027, 5, 1),
                LocalDate.of(2027, 5, 7), 20, new BigDecimal("499.00"), travel.getVersion(), null,
                List.of(new TravelDtos.DestinationRequest("Fes")), null, null, null);

        travelService.update(travelId, request, managerId, "TRAVEL_MANAGER");

        verifyNoInteractions(userApi);
    }

    @Test
    void updateToAUserWhoIsNotAManagerIs409() {
        UUID traveler = UUID.randomUUID();
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(userApi.get(traveler)).thenReturn(new UserInfo(traveler, "TRAVELER"));
        var request = new TravelDtos.UpdateTravelRequest("Renamed", null, LocalDate.of(2027, 5, 1),
                LocalDate.of(2027, 5, 7), 20, new BigDecimal("499.00"), travel.getVersion(), traveler,
                List.of(new TravelDtos.DestinationRequest("Fes")), null, null, null);

        assertThatThrownBy(() -> travelService.update(travelId, request, UUID.randomUUID(), "ADMIN"))
                .isInstanceOf(TravelConflictException.class);
        assertThat(travel.getManagerId()).isEqualTo(managerId);
    }

    @Test
    void reassignMovesEveryTravelAndReturnsTheCount() {
        UUID target = UUID.randomUUID();
        when(userApi.get(target)).thenReturn(manager(target));
        Travel second = new Travel("Second tour", null, LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7), 10,
                new BigDecimal("100.00"), managerId);
        Travel third = new Travel("Third tour", null, LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7), 10,
                new BigDecimal("100.00"), managerId);
        when(travelRepository.findAllByManagerId(managerId)).thenReturn(List.of(travel, second, third));
        when(travelRepository.reassignManager(managerId, target)).thenReturn(3);
        when(travelRepository.findById(any())).thenAnswer(invocation -> Optional.of(new Travel("Reassigned", null,
                LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7), 10, new BigDecimal("100.00"), target)));

        var response = travelService.reassign(new TravelDtos.ReassignRequest(managerId, target));

        assertThat(response.reassigned()).isEqualTo(3);
        verify(outboxEventService, org.mockito.Mockito.times(3)).recordTravelSaved(any(Travel.class));
    }

    @Test
    void reassignToTheSameManagerIs400() {
        var request = new TravelDtos.ReassignRequest(managerId, managerId);

        assertThatThrownBy(() -> travelService.reassign(request)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(userApi);
    }

    @Test
    void reassignToAUserWhoIsNotAManagerIs409() {
        UUID target = UUID.randomUUID();
        when(userApi.get(target)).thenReturn(new UserInfo(target, "TRAVELER"));
        var request = new TravelDtos.ReassignRequest(managerId, target);

        assertThatThrownBy(() -> travelService.reassign(request)).isInstanceOf(TravelConflictException.class);
        verify(travelRepository, never()).reassignManager(any(), any());
    }

    private static UserInfo manager(UUID id) {
        return new UserInfo(id, "TRAVEL_MANAGER");
    }

    private static TravelDtos.CreateTravelRequest createRequest(UUID manager) {
        return new TravelDtos.CreateTravelRequest("Morocco Tour", null, LocalDate.of(2027, 5, 1),
                LocalDate.of(2027, 5, 7), 20, new BigDecimal("499.00"), manager,
                List.of(new TravelDtos.DestinationRequest("Marrakech")), null, null, null);
    }
}
