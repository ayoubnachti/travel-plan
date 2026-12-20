package com.travelplan.travel.security;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.cloud.client.serviceregistry.Registration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import com.travelplan.travel.travel.TravelService;

/**
 * The audit checks (ADR-013) on the travel service: no token 401, other roles
 * 403, ADMIN 200, bad tokens 401. Uses the ping endpoint as the protected API.
 */
// Web slice only, no Vault: its imports load nothing, on-not-found=ignore stops
// Boot failing on them.
@WebMvcTest(properties = {"spring.cloud.vault.enabled=false", "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class SecurityTest {

    private static final String API = "/api/travels/ping";

    @MockitoBean
    private TravelService travelService;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private Registration registration;

    @BeforeEach
    void instanceId() {
        given(registration.getInstanceId()).willReturn("travel:test");
    }

    @Test
    void noTokenGives401ProblemDetailWithBearerChallenge() throws Exception {
        expectProblem(mvc.perform(get(API)), 401)
                .andExpect(header().string("WWW-Authenticate", containsString("Bearer")));
    }

    @Test
    void travelerTokenGives403ProblemDetail() throws Exception {
        expectProblem(call(TestSecurity.token("TRAVELER")), 403)
                .andExpect(jsonPath("$.detail").value("You don't have access to this API."));
    }

    @Test
    void travelManagerTokenGives403() throws Exception {
        expectProblem(call(TestSecurity.token("TRAVEL_MANAGER")), 403);
    }

    @Test
    void adminTokenGives200() throws Exception {
        call(TestSecurity.token("ADMIN")).andExpect(status().isOk()).andExpect(jsonPath("$.service").value("travel"));
    }

    @Test
    void changedTokenGives401() throws Exception {
        String[] parts = TestSecurity.token("TRAVELER").split("\\.");
        // Payload of an ADMIN token glued to the TRAVELER token's signature.
        String adminPayload = TestSecurity.token("ADMIN").split("\\.")[1];
        expectProblem(call(parts[0] + "." + adminPayload + "." + parts[2]), 401);
    }

    @Test
    void expiredTokenGives401() throws Exception {
        Instant longAgo = Instant.now().minus(Duration.ofMinutes(30));
        expectProblem(call(TestSecurity.token("ADMIN", TestSecurity.ISSUER, longAgo, TestSecurity.keys())), 401);
    }

    @Test
    void tokenFromAnotherIssuerGives401() throws Exception {
        expectProblem(call(TestSecurity.token("ADMIN", "someone-else", Instant.now(), TestSecurity.keys())), 401);
    }

    @Test
    void tokenSignedWithAnotherKeyGives401() throws Exception {
        expectProblem(call(TestSecurity.token("ADMIN", TestSecurity.ISSUER, Instant.now(), TestSecurity.newKeyPair())),
                401);
    }

    private ResultActions call(String token) throws Exception {
        return mvc.perform(get(API).header("Authorization", "Bearer " + token));
    }

    private static ResultActions expectProblem(ResultActions result, int status) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.status").value(status));
    }
}
