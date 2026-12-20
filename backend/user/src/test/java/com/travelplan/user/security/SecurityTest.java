package com.travelplan.user.security;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.user.PingController;
import com.travelplan.user.account.MeController;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.cloud.client.serviceregistry.Registration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The audit checks (ADR-013): no token 401, wrong role 403, right role 200, bad
 * tokens 401.
 */
@WebMvcTest(controllers = {MeController.class, PingController.class}, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class SecurityTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private Registration registration;

    @Test
    void noTokenGives401ProblemDetailWithBearerChallenge() throws Exception {
        expectProblem(mvc.perform(get("/api/users/me")), 401)
                .andExpect(header().string("WWW-Authenticate", containsString("Bearer")));
    }

    @Test
    void everyRoleCanAskWhoAmI() throws Exception {
        for (String role : new String[]{"TRAVELER", "TRAVEL_MANAGER", "ADMIN"}) {
            me(TestSecurity.token(role)).andExpect(status().isOk()).andExpect(jsonPath("$.role").value(role))
                    .andExpect(jsonPath("$.username").value(role.toLowerCase()));
        }
    }

    @Test
    void unknownRoleGives403() throws Exception {
        expectProblem(me(TestSecurity.token("SOMETHING_ELSE")), 403);
    }

    @Test
    void changedTokenGives401() throws Exception {
        String token = TestSecurity.token("TRAVELER");
        String[] parts = token.split("\\.");
        // Payload of an ADMIN token glued to the TRAVELER token's signature.
        String adminPayload = TestSecurity.token("ADMIN").split("\\.")[1];
        expectProblem(me(parts[0] + "." + adminPayload + "." + parts[2]), 401);
    }

    @Test
    void expiredTokenGives401() throws Exception {
        Instant longAgo = Instant.now().minus(Duration.ofMinutes(30));
        expectProblem(me(TestSecurity.token("ADMIN", TestSecurity.ISSUER, longAgo, TestSecurity.keys())), 401);
    }

    @Test
    void tokenFromAnotherIssuerGives401() throws Exception {
        expectProblem(me(TestSecurity.token("ADMIN", "someone-else", Instant.now(), TestSecurity.keys())), 401);
    }

    @Test
    void tokenSignedWithAnotherKeyGives401() throws Exception {
        expectProblem(me(TestSecurity.token("ADMIN", TestSecurity.ISSUER, Instant.now(), TestSecurity.newKeyPair())),
                401);
    }

    @Test
    void pingNeedsAnAdminToken() throws Exception {
        given(registration.getInstanceId()).willReturn("user:test");
        expectProblem(mvc.perform(get("/api/users/ping")), 401);
        for (String role : new String[]{"TRAVELER", "TRAVEL_MANAGER"}) {
            expectProblem(
                    mvc.perform(get("/api/users/ping").header("Authorization", "Bearer " + TestSecurity.token(role))),
                    403).andExpect(jsonPath("$.detail").value("You don't have access to this API."));
        }
        mvc.perform(get("/api/users/ping").header("Authorization", "Bearer " + TestSecurity.token("ADMIN")))
                .andExpect(status().isOk());
    }

    private ResultActions me(String token) throws Exception {
        return mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + token));
    }

    private static ResultActions expectProblem(ResultActions result, int status) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.status").value(status));
    }
}
