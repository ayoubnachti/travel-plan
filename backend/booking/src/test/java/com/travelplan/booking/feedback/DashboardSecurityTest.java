package com.travelplan.booking.feedback;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.booking.feedback.DashboardModels.AdminDashboard;
import com.travelplan.booking.feedback.DashboardModels.ManagerDashboard;
import com.travelplan.booking.security.TestSecurity;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Each role on both dashboard routes (TP-108), with the real SecurityConfig.
 */
@WebMvcTest(controllers = {DashboardStatsController.class, ReportsStatsController.class}, properties = {
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class DashboardSecurityTest {
    private static final String ME = "/api/stats/managers/me";
    private static final String ADMIN = "/api/stats/admin";

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private DashboardStatsService dashboards;
    @MockitoBean
    private ReportsStatsService reports;

    @BeforeEach
    void answers() {
        given(dashboards.manager(any(UUID.class)))
                .willReturn(new ManagerDashboard(BigDecimal.ZERO, List.of(), 0, 0, List.of()));
        given(dashboards.admin()).willReturn(new AdminDashboard(List.of(), 0, List.of(), List.of(), List.of()));
    }

    @Test
    void travelerGets403OnBothRoutes() throws Exception {
        getAs("TRAVELER", ME).andExpect(status().isForbidden())
                .andExpect(header().string("Content-Type", containsString("application/problem+json")));
        getAs("TRAVELER", ADMIN).andExpect(status().isForbidden());
        verify(dashboards, never()).manager(any(UUID.class));
        verify(dashboards, never()).admin();
    }

    @Test
    void managerGetsOwnDashboardButNotTheAdminOne() throws Exception {
        getAs("TRAVEL_MANAGER", ME).andExpect(status().isOk()).andExpect(jsonPath("$.travelCount").value(0));
        verify(dashboards).manager(UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11"));
        getAs("TRAVEL_MANAGER", ADMIN).andExpect(status().isForbidden());
    }

    @Test
    void adminGetsBoth() throws Exception {
        getAs("ADMIN", ME).andExpect(status().isOk());
        getAs("ADMIN", ADMIN).andExpect(status().isOk()).andExpect(jsonPath("$.managers").isArray());
    }

    @Test
    void noTokenGets401OnBothRoutes() throws Exception {
        mvc.perform(get(ME)).andExpect(status().isUnauthorized())
                .andExpect(header().string("Content-Type", containsString("application/problem+json")));
        mvc.perform(get(ADMIN)).andExpect(status().isUnauthorized());
    }

    @Test
    void travelerStillReadsAManagerPage() throws Exception {
        getAs("TRAVELER", "/api/stats/managers/" + UUID.randomUUID()).andExpect(status().isOk());
    }

    private ResultActions getAs(String role, String path) throws Exception {
        return mvc.perform(get(path).header("Authorization", "Bearer " + TestSecurity.token(role)));
    }
}
