package com.travelplan.travel.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.travelplan.travel.client.UserApi.UserInfo;
import java.io.IOException;
import java.net.ConnectException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * The user client exactly as RemoteClientsConfig builds it, against a fake user
 * service: fields read, caller's token sent, 404, 5xx and no answer.
 */
class RemoteClientsTest {

    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String URL = "http://user/api/users/" + ID;

    private MockRestServiceServer server;
    private UserApi users;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = new RemoteClientsConfig().loadBalancedRestClientBuilder();
        server = MockRestServiceServer.bindTo(builder).build();
        users = RemoteClientsConfig.client(builder, "http://user", "user", UserApi.class);
        Jwt jwt = new Jwt("caller-token", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "RS256"),
                Map.of("sub", "admin"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readsTheRoleIgnoresOtherFieldsAndForwardsTheToken() {
        server.expect(requestTo(URL)).andExpect(header("Authorization", "Bearer caller-token"))
                .andRespond(withSuccess("""
                        {"id":"%s","username":"manager1","email":"m1@example.com","fullName":"Manager One",
                         "role":"TRAVEL_MANAGER","createdAt":"2026-12-15T10:00:00Z"}""".formatted(ID),
                        MediaType.APPLICATION_JSON));

        UserInfo user = users.get(ID);

        assertThat(user).isEqualTo(new UserInfo(ID, "TRAVEL_MANAGER"));
        assertThat(user.isTravelManager()).isTrue();
        server.verify();
    }

    @Test
    void notFoundGives404Exception() {
        server.expect(requestTo(URL)).andRespond(withResourceNotFound());

        assertThatThrownBy(() -> users.get(ID)).isInstanceOf(RemoteNotFoundException.class)
                .hasMessage("No user with id " + ID + ".");
    }

    @Test
    void serverErrorGivesUnavailable() {
        server.expect(requestTo(URL)).andRespond(withServerError());

        assertThatThrownBy(() -> users.get(ID)).isInstanceOf(DependencyUnavailableException.class)
                .hasMessageStartingWith("The user service is not available");
    }

    @Test
    void noAnswerGivesUnavailable() {
        server.expect(requestTo(URL)).andRespond(withException(new ConnectException("Connection refused")));

        assertThatThrownBy(() -> users.get(ID)).isInstanceOf(DependencyUnavailableException.class)
                .hasCauseInstanceOf(IOException.class);
    }
}
