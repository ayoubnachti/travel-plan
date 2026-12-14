package com.travelplan.travel.repository;

import com.travelplan.travel.domain.Travel;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TravelRepository extends JpaRepository<Travel, UUID> {

    List<Travel> findAllByManagerId(UUID managerId);
}
