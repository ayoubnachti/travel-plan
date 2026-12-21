package com.travelplan.travel.travel;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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
    public ResponseEntity<TravelDtos.TravelResponse> create(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody TravelDtos.CreateTravelRequest request) {

        return ResponseEntity.status(HttpStatus.CREATED).body(travelService.create(request, userId(jwt), role(jwt)));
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

    @PostMapping("/republish")
    public ResponseEntity<TravelDtos.RepublishResponse> republish() {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(travelService.republish());
    }

    @GetMapping
    public ResponseEntity<List<TravelDtos.TravelResponse>> findAll(@RequestParam(required = false) UUID managerId,
            @AuthenticationPrincipal Jwt jwt) {

        return ResponseEntity.ok(travelService.findAll(managerId, userId(jwt), role(jwt)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<TravelDtos.TravelResponse> findById(@PathVariable UUID id) {

        return ResponseEntity.ok(travelService.findById(id));
    }

    @GetMapping("/upcoming")
    public ResponseEntity<TravelDtos.TravelPageResponse> upcoming(@RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok(travelService.findUpcoming(page, size));
    }

    @PutMapping("/{id}")
    public ResponseEntity<TravelDtos.TravelResponse> update(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody TravelDtos.UpdateTravelRequest request) {

        return ResponseEntity.ok(travelService.update(id, request, userId(jwt), role(jwt)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        travelService.delete(id, userId(jwt), role(jwt));
        return ResponseEntity.noContent().build();
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }

    private static String role(Jwt jwt) {
        return jwt.getClaimAsString("role");
    }
}
