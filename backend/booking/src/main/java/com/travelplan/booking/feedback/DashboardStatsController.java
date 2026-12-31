package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.DashboardModels.AdminDashboard;
import static com.travelplan.booking.feedback.DashboardModels.ManagerDashboard;

import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** L10 dashboards (TP-108). Roles are checked in SecurityConfig. */
@RestController
class DashboardStatsController {
    private final DashboardStatsService service;

    DashboardStatsController(DashboardStatsService service) {
        this.service = service;
    }

    /** The caller's own numbers: a manager, or ADMIN. */
    @GetMapping("/api/stats/managers/me")
    ManagerDashboard me(@AuthenticationPrincipal Jwt token) {
        return service.manager(UUID.fromString(token.getSubject()));
    }

    @GetMapping("/api/stats/admin")
    AdminDashboard admin() {
        return service.admin();
    }
}
