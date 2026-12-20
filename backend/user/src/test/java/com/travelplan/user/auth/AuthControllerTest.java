package com.travelplan.user.auth;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.user.account.UserConflictException;
import com.travelplan.user.account.UserDtos.SignUpRequest;
import com.travelplan.user.security.TestSecurity;
import com.travelplan.user.token.AccessToken;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AuthController.class, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore"})
@Import({AuthConfig.class, RefreshCookies.class, TestSecurity.class})
class AuthControllerTest {

    static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

    private static final String SIGN_UP = """
            {"username":"salma","email":"salma@example.com","fullName":"Salma Idrissi",
             "password":"long-enough-pass"}""";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuthService authService;

    private final Session session = new Session(new AccessToken("access.jwt", NOW.plusSeconds(900)), "raw-refresh",
            NOW.plusSeconds(7 * 24 * 3600), NOW);

    @Test
    void loginReturnsTheAccessTokenAndSetsTheRefreshCookie() throws Exception {
        given(authService.login("admin", "secret")).willReturn(session);

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"secret\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access.jwt"))
                .andExpect(jsonPath("$.tokenType").value("Bearer")).andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Set-Cookie",
                        allOf(containsString("refresh_token=raw-refresh"), containsString("Path=/api/auth"),
                                containsString("Max-Age=604800"), containsString("Secure"), containsString("HttpOnly"),
                                containsString("SameSite=Strict"))));
    }

    @Test
    void registerNeedsNoTokenAndLogsTheUserIn() throws Exception {
        given(authService
                .register(new SignUpRequest("salma", "salma@example.com", "Salma Idrissi", "long-enough-pass")))
                .willReturn(session);

        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(SIGN_UP))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.accessToken").value("access.jwt"))
                .andExpect(jsonPath("$.tokenType").value("Bearer")).andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Set-Cookie", containsString("refresh_token=raw-refresh")));
    }

    @Test
    void registerIgnoresARoleInTheBody() throws Exception {
        // Same request object as without a role: nothing carries ADMIN to the service.
        given(authService
                .register(new SignUpRequest("salma", "salma@example.com", "Salma Idrissi", "long-enough-pass")))
                .willReturn(session);

        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(SIGN_UP.replace("}", ",\"role\":\"ADMIN\"}"))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").value("access.jwt"));
    }

    @Test
    void registerWithInvalidFieldsGives400() throws Exception {
        String[] bodies = {SIGN_UP.replace("\"salma\"", "\"ab\""), SIGN_UP.replace("\"salma\"", "\"bad name!\""),
                SIGN_UP.replace("salma@example.com", "not-an-email"), SIGN_UP.replace("Salma Idrissi", "  "),
                SIGN_UP.replace("long-enough-pass", "short"), SIGN_UP.replace("long-enough-pass", "x".repeat(73)), "{}",
                "{not json"};
        for (String body : bodies) {
            mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(header().string("Content-Type", containsString("application/problem+json")));
        }
        verifyNoInteractions(authService);
    }

    @Test
    void registerWithATakenUsernameGives409() throws Exception {
        given(authService.register(any())).willThrow(new UserConflictException("Username 'salma' is already taken."));

        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(SIGN_UP))
                .andExpect(status().isConflict())
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.detail").value("Username 'salma' is already taken."));
    }

    @Test
    void blankFieldsGive400ProblemDetail() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"\",\"password\":\"\"}")).andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void brokenJsonGives400ProblemDetail() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", containsString("application/problem+json")));
    }

    @Test
    void badCredentialsGive401ProblemDetail() throws Exception {
        given(authService.login("admin", "wrong")).willThrow(new InvalidCredentialsException());

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"wrong\"}")).andExpect(status().isUnauthorized())
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.detail").value("Invalid username or password."));
    }

    @Test
    void refreshWithTheCookieReturnsANewSession() throws Exception {
        given(authService.refresh("raw-old")).willReturn(session);

        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("refresh_token", "raw-old"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access.jwt"))
                .andExpect(header().string("Set-Cookie", containsString("refresh_token=raw-refresh")));
    }

    @Test
    void refreshWithoutAValidCookieGives401AndClearsTheCookie() throws Exception {
        given(authService.refresh(null)).willThrow(new InvalidRefreshTokenException());

        mvc.perform(post("/api/auth/refresh")).andExpect(status().isUnauthorized())
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(header().string("Set-Cookie",
                        allOf(containsString("refresh_token="), containsString("Max-Age=0"))));
    }

    @Test
    void logoutClearsTheCookie() throws Exception {
        mvc.perform(post("/api/auth/logout").cookie(new Cookie("refresh_token", "raw-old")))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Set-Cookie", containsString("Max-Age=0")));
    }

    @Test
    void refreshIgnoresAnExpiredBearerHeader() throws Exception {
        given(authService.refresh("raw-old")).willReturn(session);
        String expired = TestSecurity.token("ADMIN", TestSecurity.ISSUER, NOW.minusSeconds(3600), TestSecurity.keys());

        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("refresh_token", "raw-old")).header("Authorization",
                "Bearer " + expired)).andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access.jwt"));
    }

    @Test
    void logoutIgnoresAnExpiredBearerHeader() throws Exception {
        String expired = TestSecurity.token("ADMIN", TestSecurity.ISSUER, NOW.minusSeconds(3600), TestSecurity.keys());

        mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + expired))
                .andExpect(status().isNoContent());
    }
}
