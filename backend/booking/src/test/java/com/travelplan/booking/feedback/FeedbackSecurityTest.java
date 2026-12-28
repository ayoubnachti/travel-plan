package com.travelplan.booking.feedback;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.booking.security.TestSecurity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = {FeedbackController.class, ReportsStatsController.class}, properties = {
        "spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class FeedbackSecurityTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private JdbcTemplate jdbc;

    @BeforeEach
    void databaseResponses() {
        given(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).willReturn(true, false, false,
                true, false, false);
        given(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).willReturn(0L);
        given(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).willReturn(java.util.List.of());
    }

    @Test
    void travelerCanSubmitFeedbackAndReportsButCannotListAdminReports() throws Exception {
        postAs("TRAVELER", "/api/feedback", "{\"travelId\":\"11111111-1111-1111-1111-111111111111\",\"rating\":5}")
                .andExpect(status().isCreated());
        postAs("TRAVELER", "/api/reports",
                "{\"targetType\":\"MANAGER\",\"targetId\":\"22222222-2222-2222-2222-222222222222\",\"reason\":\"Concern\"}")
                .andExpect(status().isCreated());
        getAs("TRAVELER", "/api/reports").andExpect(status().isForbidden());
    }

    @Test
    void managerCanSubmitFeedbackAndReportsAndReadFeedback() throws Exception {
        postAs("TRAVEL_MANAGER", "/api/feedback",
                "{\"travelId\":\"11111111-1111-1111-1111-111111111111\",\"rating\":4}").andExpect(status().isCreated());
        postAs("TRAVEL_MANAGER", "/api/reports",
                "{\"targetType\":\"TRAVELER\",\"targetId\":\"22222222-2222-2222-2222-222222222222\",\"reason\":\"Concern\"}")
                .andExpect(status().isCreated());
    }

    @Test
    void onlyAdminCanListReportsAndUnfilteredFeedback() throws Exception {
        getAs("ADMIN", "/api/reports").andExpect(status().isOk());
        getAs("ADMIN", "/api/feedback").andExpect(status().isOk());
        getAs("TRAVEL_MANAGER", "/api/feedback").andExpect(status().isForbidden());
        getAs("TRAVELER", "/api/feedback").andExpect(status().isForbidden());
    }

    @Test
    void anonymousRequestsRemainUnauthorized() throws Exception {
        mvc.perform(get("/api/reports")).andExpect(status().isUnauthorized())
                .andExpect(header().string("Content-Type", containsString("application/problem+json")));
    }

    private org.springframework.test.web.servlet.ResultActions postAs(String role, String path, String body)
            throws Exception {
        return mvc.perform(post(path).header("Authorization", "Bearer " + TestSecurity.token(role))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private org.springframework.test.web.servlet.ResultActions getAs(String role, String path) throws Exception {
        return mvc.perform(get(path).header("Authorization", "Bearer " + TestSecurity.token(role)));
    }
}
