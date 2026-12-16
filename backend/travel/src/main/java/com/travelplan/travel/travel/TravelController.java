package com.travelplan.travel.travel;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/travels")
@Validated
public class TravelController {

    private final TravelService travelService;

    public TravelController(TravelService travelService) {
        this.travelService = travelService;
    }

    @PostMapping
    public ResponseEntity<TravelDtos.TravelResponse> create(
            @Valid @RequestBody TravelDtos.CreateTravelRequest request) {

        return ResponseEntity.status(HttpStatus.CREATED).body(travelService.create(request));
    }

    /**
     * Moves all travels of one manager to another (TP-16): the step before deleting
     * or demoting a manager who still has travels (ADR-015).
     */
    @PostMapping("/reassign")
    public ResponseEntity<TravelDtos.ReassignResponse> reassign(
            @Valid @RequestBody TravelDtos.ReassignRequest request) {

        return ResponseEntity.ok(travelService.reassign(request));
    }

    @GetMapping
    public ResponseEntity<List<TravelDtos.TravelResponse>> findAll(@RequestParam(required = false) UUID managerId) {

        return ResponseEntity.ok(travelService.findAll(managerId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<TravelDtos.TravelResponse> findById(@PathVariable UUID id) {

        return ResponseEntity.ok(travelService.findById(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<TravelDtos.TravelResponse> update(@PathVariable UUID id,
            @Valid @RequestBody TravelDtos.UpdateTravelRequest request) {

        return ResponseEntity.ok(travelService.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        travelService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
