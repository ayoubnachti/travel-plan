package com.travelplan.travel.travel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelplan.travel.client.DependencyUnavailableException;
import com.travelplan.travel.client.RemoteNotFoundException;
import com.travelplan.travel.client.UserApi;
import com.travelplan.travel.client.UserApi.UserInfo;
import com.travelplan.travel.domain.Travel;
import com.travelplan.travel.repository.TravelRepository;
import com.travelplan.travel.service.TravelConflictException;
import com.travelplan.travel.service.TravelNotFoundException;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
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

    @InjectMocks
    private TravelService travelService;

    private UUID managerId;
    private UUID travelId;
    private Travel travel;

    @BeforeEach
    void setUp() {
        managerId = UUID.randomUUID();
        travel = new Travel("Morocco Tour", "A trip around Morocco", LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7),
                20, managerId);
        travelId = travel.getId();
    }

    @Test
    void createSavesTravelWithManagerAndChildren() {
        when(userApi.get(managerId)).thenReturn(manager(managerId));
        when(travelRepository.saveAndFlush(any(Travel.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var request = new TravelDtos.CreateTravelRequest("Morocco Tour", "A trip around Morocco",
                LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7), 20, managerId,
                List.of(new TravelDtos.DestinationRequest("Marrakech")),
                List.of(new TravelDtos.ActivityRequest("CULTURE", "Museum visit")), null, null);

        var response = travelService.create(request);

        assertThat(response.id()).isNotNull();
        assertThat(response.managerId()).isEqualTo(managerId);
        assertThat(response.destinations()).hasSize(1);
        assertThat(response.activities()).hasSize(1);

        verify(travelRepository).saveAndFlush(any(Travel.class));
        verify(entityManager).refresh(any(Travel.class));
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

        var responses = travelService.findAll(managerId);

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).managerId()).isEqualTo(managerId);
    }

    @Test
    void updateChangesTravelAndReplacesChildrenAndManager() {
        travel.addDestination("Old destination");

        UUID newManagerId = UUID.randomUUID();

        when(userApi.get(newManagerId)).thenReturn(manager(newManagerId));
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(travelRepository.saveAndFlush(any(Travel.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var request = new TravelDtos.UpdateTravelRequest("Updated Morocco Tour", "Updated description",
                LocalDate.of(2027, 6, 1), LocalDate.of(2027, 6, 10), 30, travel.getVersion(), newManagerId,
                List.of(new TravelDtos.DestinationRequest("Casablanca")),
                List.of(new TravelDtos.ActivityRequest("SPORT", "Surfing")), null, null);

        var response = travelService.update(travelId, request);

        assertThat(response.title()).isEqualTo("Updated Morocco Tour");
        assertThat(response.capacity()).isEqualTo(30);
        assertThat(response.managerId()).isEqualTo(newManagerId);
        assertThat(response.destinations()).extracting(TravelDtos.DestinationResponse::name)
                .containsExactly("Casablanca");
        assertThat(response.activities()).hasSize(1);

        verify(entityManager).refresh(travel);
    }

    @Test
    void updateRejectsStaleVersion() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));

        var request = new TravelDtos.UpdateTravelRequest("Updated Tour", "Description", LocalDate.of(2027, 6, 1),
                LocalDate.of(2027, 6, 10), 30, travel.getVersion() + 1, managerId,
                List.of(new TravelDtos.DestinationRequest("Casablanca")), null, null, null);

        assertThatThrownBy(() -> travelService.update(travelId, request)).isInstanceOf(TravelConflictException.class);
    }

    @Test
    void createRejectsInvalidDateRange() {
        var request = new TravelDtos.CreateTravelRequest("Invalid Tour", "Description", LocalDate.of(2027, 5, 10),
                LocalDate.of(2027, 5, 1), 20, managerId, List.of(new TravelDtos.DestinationRequest("Marrakech")), null,
                null, null);

        assertThatThrownBy(() -> travelService.create(request)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deleteRemovesExistingTravel() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));

        travelService.delete(travelId);

        var order = inOrder(outboxEventService, travelRepository);
        order.verify(outboxEventService).recordTravelDeleted(travel);
        order.verify(travelRepository).delete(travel);
    }

    @Test
    void deleteThrowsWhenTravelDoesNotExist() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> travelService.delete(travelId)).isInstanceOf(TravelNotFoundException.class);

        verifyNoInteractions(outboxEventService);
    }

    // --- TP-16: the manager must be a TRAVEL_MANAGER (ADR-015)

    @Test
    void createWithUserWhoIsNotAManagerIs409() {
        when(userApi.get(managerId)).thenReturn(new UserInfo(managerId, "ADMIN"));
        var request = createRequest(managerId);

        assertThatThrownBy(() -> travelService.create(request)).isInstanceOf(TravelConflictException.class)
                .hasMessageContaining("is not a TRAVEL_MANAGER");
        verify(travelRepository, never()).saveAndFlush(any(Travel.class));
    }

    @Test
    void createWithUnknownManagerIs404() {
        when(userApi.get(managerId)).thenThrow(new RemoteNotFoundException("user", managerId.toString()));
        var request = createRequest(managerId);

        assertThatThrownBy(() -> travelService.create(request)).isInstanceOf(RemoteNotFoundException.class);
        verify(travelRepository, never()).saveAndFlush(any(Travel.class));
    }

    @Test
    void createWhileUserIsDownIs503() {
        when(userApi.get(managerId)).thenThrow(new DependencyUnavailableException("user", null));
        var request = createRequest(managerId);

        assertThatThrownBy(() -> travelService.create(request)).isInstanceOf(DependencyUnavailableException.class);
        verify(travelRepository, never()).saveAndFlush(any(Travel.class));
    }

    @Test
    void updateKeepingTheSameManagerDoesNotAskUser() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(travelRepository.saveAndFlush(any(Travel.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var request = new TravelDtos.UpdateTravelRequest("Renamed", null, LocalDate.of(2027, 5, 1),
                LocalDate.of(2027, 5, 7), 20, travel.getVersion(), managerId,
                List.of(new TravelDtos.DestinationRequest("Fes")), null, null, null);

        travelService.update(travelId, request);

        verifyNoInteractions(userApi);
    }

    @Test
    void updateToAUserWhoIsNotAManagerIs409() {
        UUID traveler = UUID.randomUUID();
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(userApi.get(traveler)).thenReturn(new UserInfo(traveler, "TRAVELER"));
        var request = new TravelDtos.UpdateTravelRequest("Renamed", null, LocalDate.of(2027, 5, 1),
                LocalDate.of(2027, 5, 7), 20, travel.getVersion(), traveler,
                List.of(new TravelDtos.DestinationRequest("Fes")), null, null, null);

        assertThatThrownBy(() -> travelService.update(travelId, request)).isInstanceOf(TravelConflictException.class);
        assertThat(travel.getManagerId()).isEqualTo(managerId);
    }

    @Test
    void reassignMovesEveryTravelAndReturnsTheCount() {
        UUID target = UUID.randomUUID();
        when(userApi.get(target)).thenReturn(manager(target));
        when(travelRepository.reassignManager(managerId, target)).thenReturn(3);

        var response = travelService.reassign(new TravelDtos.ReassignRequest(managerId, target));

        assertThat(response.reassigned()).isEqualTo(3);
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
                LocalDate.of(2027, 5, 7), 20, manager, List.of(new TravelDtos.DestinationRequest("Marrakech")), null,
                null, null);
    }
}
