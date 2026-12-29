package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.FeedbackModels.CreateReport;
import static com.travelplan.booking.feedback.FeedbackModels.ManagerStats;
import static com.travelplan.booking.feedback.FeedbackModels.Page;
import static com.travelplan.booking.feedback.FeedbackModels.Report;
import static com.travelplan.booking.feedback.FeedbackModels.ReportView;
import static com.travelplan.booking.feedback.FeedbackModels.TargetType;
import static com.travelplan.booking.feedback.FeedbackModels.TravelerStats;

import com.travelplan.booking.booking.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReportsStatsController {
    private final ReportsStatsService service;

    ReportsStatsController(ReportsStatsService service) {
        this.service = service;
    }

    record ReportRequest(@NotNull TargetType targetType, @NotNull UUID targetId,
            @NotBlank @Size(max = 2000) String reason) {
    }

    @PostMapping("/api/reports")
    @ResponseStatus(HttpStatus.CREATED)
    Report report(@AuthenticationPrincipal Jwt token, @Valid @RequestBody ReportRequest request) {
        return service.report(UUID.fromString(token.getSubject()),
                new CreateReport(request.targetType(), request.targetId(), request.reason()));
    }

    @GetMapping("/api/reports")
    Page<ReportView> reports(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.reports(page, size);
    }

    @GetMapping("/api/stats/managers/{id}")
    ManagerStats manager(@PathVariable UUID id) {
        return service.manager(id);
    }

    @GetMapping("/api/stats/travelers/{id}")
    TravelerStats traveler(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        return service.traveler(Caller.of(token), id);
    }
}
