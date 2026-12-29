package com.travelplan.catalog.recommendation;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.catalog.security.TestSecurity;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = RecommendationController.class, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class RecommendationControllerTest {
    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private RecommendationService service;

    @Test
    void everyAuthenticatedRoleCanRequestRecommendations() throws Exception {
        given(service.forUser(org.mockito.ArgumentMatchers.any())).willReturn(List.of());
        for (String role : List.of("TRAVELER", "TRAVEL_MANAGER", "ADMIN")) {
            mvc.perform(get("/api/recommendations")
                    .header("Authorization", "Bearer " + TestSecurity.token(role)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$").isArray());
        }
    }

    @Test
    void neo4jFailureIsReturnedAs503() throws Exception {
        given(service.forUser(org.mockito.ArgumentMatchers.any()))
                .willThrow(new RecommendationUnavailableException(new IllegalStateException("Neo4j down")));

        mvc.perform(get("/api/recommendations").header("Authorization", "Bearer " + TestSecurity.token("TRAVELER")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Recommendations are temporarily unavailable."));
    }
}
