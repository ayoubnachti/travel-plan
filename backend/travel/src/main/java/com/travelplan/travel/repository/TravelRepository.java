package com.travelplan.travel.repository;

import com.travelplan.travel.domain.Travel;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TravelRepository extends JpaRepository<Travel, UUID> {

    List<Travel> findAllByManagerId(UUID managerId);

    Page<Travel> findAllByStartDateGreaterThanEqual(LocalDate startDate, Pageable pageable);

    /**
     * Moves every travel of one manager to another in one statement (TP-16,
     * ADR-015). The version goes up too, so a PUT built on an older copy gets 409
     * instead of putting the old manager back.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Travel t set t.managerId = :to, t.version = t.version + 1 where t.managerId = :from")
    int reassignManager(@Param("from") UUID from, @Param("to") UUID to);
}
