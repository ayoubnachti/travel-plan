package com.travelplan.user.account;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.user.auth.AuthProperties;
import com.travelplan.user.auth.RefreshCookies;
import com.travelplan.user.security.TestSecurity;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * {@code DELETE /api/users/me} (TP-110): 204 with the refresh cookie cleared
 * for every role, 401 without a token, 409 from the service's rules. The rules
 * themselves are in UserServiceTest.
 */
@WebMvcTest(controllers = OwnAccountController.class, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore"})
@Import({TestSecurity.class, RefreshCookies.class, OwnAccountControllerTest.CookieSettings.class})
class OwnAccountControllerTest {

    /** Subject of every TestSecurity token. */
    private static final UUID ME = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11");

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AuthProperties.class)
    static class CookieSettings {
    }

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UserService userService;

    @Test
    void everyRoleGets204AndTheRefreshCookieIsCleared() throws Exception {
        for (String role : new String[]{"TRAVELER", "TRAVEL_MANAGER", "ADMIN"}) {
            as(role).andExpect(status().isNoContent())
                    .andExpect(header().string("Set-Cookie",
                            allOf(containsString("refresh_token=;"), containsString("Path=/api/auth"),
                                    containsString("Max-Age=0"), containsString("HttpOnly"),
                                    containsString("SameSite=Strict"))));
        }
    }

    @Test
    void theIdComesFromTheToken() throws Exception {
        as("TRAVELER").andExpect(status().isNoContent());

        verify(userService).deleteOwnAccount(ME);
    }

    @Test
    void noTokenGives401() throws Exception {
        problem(mvc.perform(delete("/api/users/me")), 401);
        verifyNoInteractions(userService);
    }

    @Test
    void theLastAdminGets409() throws Exception {
        willThrow(new UserConflictException("You are the last ADMIN: make another account ADMIN first."))
                .given(userService).deleteOwnAccount(ME);

        problem(as("ADMIN"), 409).andExpect(jsonPath("$.detail").value(containsString("last ADMIN")));
    }

    @Test
    void aManagerWithTravelsGets409() throws Exception {
        willThrow(new UserConflictException(
                "You still manage 2 travel(s). Delete them, or ask an admin to reassign them, then try again."))
                .given(userService).deleteOwnAccount(ME);

        problem(as("TRAVEL_MANAGER"), 409)
                .andExpect(jsonPath("$.detail").value(containsString("You still manage 2 travel(s)")));
    }

    private ResultActions as(String role) throws Exception {
        return mvc.perform(delete("/api/users/me").header("Authorization", "Bearer " + TestSecurity.token(role)));
    }

    private static ResultActions problem(ResultActions result, int status) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.status").value(status));
    }
}
