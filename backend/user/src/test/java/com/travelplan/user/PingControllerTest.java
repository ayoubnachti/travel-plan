package com.travelplan.user;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import com.travelplan.user.security.TestSecurity;
import org.springframework.cloud.client.serviceregistry.Registration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

// Web slice only: no database, no Vault (the full context needs user_db, checked by dev-up and the deploy).
// Vault disabled = its imports load nothing; on-not-found=ignore stops Boot failing on the mandatory import.
@Import(TestSecurity.class)
@WebMvcTest(controllers = PingController.class, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore",
        // The forced-500 test logs a stack trace on purpose; keep it out of the build
        // log.
        "logging.level.com.travelplan.user.web.ApiExceptionHandler=OFF"})
class PingControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private Registration registration;

    private static final String ADMIN = "Bearer " + TestSecurity.token("ADMIN");

    @Test
    void pingAnswersWithTheInstanceId() throws Exception {
        given(registration.getInstanceId()).willReturn("user:test-instance");

        mvc.perform(get("/api/users/ping").header("Authorization", ADMIN)).andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("user"))
                .andExpect(jsonPath("$.instance").value("user:test-instance"));
    }

    @Test
    void unexpectedErrorGives500ProblemDetailWithoutInternals() throws Exception {
        given(registration.getInstanceId()).willThrow(new IllegalStateException("db password is hunter2"));

        mvc.perform(get("/api/users/ping").header("Authorization", ADMIN)).andExpect(status().isInternalServerError())
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.detail").value("Unexpected error."))
                .andExpect(content().string(not(containsString("hunter2"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))));
    }
}
