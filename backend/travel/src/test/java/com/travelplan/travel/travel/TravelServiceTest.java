package com.travelplan.travel.travel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

@ExtendWith(MockitoExtension.class)
class TravelServiceTest {

    @Mock
    private TravelRepository travelRepository;

    @Mock
    private EntityManager entityManager;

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
        when(travelRepository.saveAndFlush(any(Travel.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var request = new TravelDtos.CreateTravelRequest("Morocco Tour", "A trip around Morocco",
                LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 7), 20,
                List.of(new TravelDtos.DestinationRequest("Marrakech")),
                List.of(new TravelDtos.ActivityRequest("CULTURE", "Museum visit")), null, null);

        var response = travelService.create(request, managerId);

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
    void updateChangesTravelAndReplacesChildren() {
        travel.addDestination("Old destination");

        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));
        when(travelRepository.saveAndFlush(any(Travel.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var request = new TravelDtos.UpdateTravelRequest("Updated Morocco Tour", "Updated description",
                LocalDate.of(2027, 6, 1), LocalDate.of(2027, 6, 10), 30, travel.getVersion(),
                List.of(new TravelDtos.DestinationRequest("Casablanca")),
                List.of(new TravelDtos.ActivityRequest("SPORT", "Surfing")), null, null);

        var response = travelService.update(travelId, request, managerId);

        assertThat(response.title()).isEqualTo("Updated Morocco Tour");
        assertThat(response.capacity()).isEqualTo(30);
        assertThat(response.destinations()).extracting(TravelDtos.DestinationResponse::name)
                .containsExactly("Casablanca");
        assertThat(response.activities()).hasSize(1);

        verify(entityManager).refresh(travel);
    }

    @Test
    void updateRejectsAnotherManager() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));

        UUID anotherManagerId = UUID.randomUUID();

        var request = new TravelDtos.UpdateTravelRequest("Updated Tour", "Description", LocalDate.of(2027, 6, 1),
                LocalDate.of(2027, 6, 10), 30, travel.getVersion(),
                List.of(new TravelDtos.DestinationRequest("Casablanca")), null, null, null);

        assertThatThrownBy(() -> travelService.update(travelId, request, anotherManagerId))
                .isInstanceOf(TravelNotFoundException.class);
    }

    @Test
    void updateRejectsStaleVersion() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));

        var request = new TravelDtos.UpdateTravelRequest("Updated Tour", "Description", LocalDate.of(2027, 6, 1),
                LocalDate.of(2027, 6, 10), 30, travel.getVersion() + 1,
                List.of(new TravelDtos.DestinationRequest("Casablanca")), null, null, null);

        assertThatThrownBy(() -> travelService.update(travelId, request, managerId))
                .isInstanceOf(TravelConflictException.class);
    }

    @Test
    void createRejectsInvalidDateRange() {
        var request = new TravelDtos.CreateTravelRequest("Invalid Tour", "Description", LocalDate.of(2027, 5, 10),
                LocalDate.of(2027, 5, 1), 20, List.of(new TravelDtos.DestinationRequest("Marrakech")), null, null,
                null);

        assertThatThrownBy(() -> travelService.create(request, managerId)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deleteRemovesExistingTravel() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.of(travel));

        travelService.delete(travelId);

        verify(travelRepository).delete(travel);
    }

    @Test
    void deleteThrowsWhenTravelDoesNotExist() {
        when(travelRepository.findById(travelId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> travelService.delete(travelId)).isInstanceOf(TravelNotFoundException.class);
    }

}
