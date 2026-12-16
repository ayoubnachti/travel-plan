package com.travelplan.user.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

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
 * The travel client exactly as RemoteClientsConfig builds it, against a fake
 * travel service: list read, caller's token sent, every error → unavailable.
 */
class RemoteClientsTest {

    private static final UUID MANAGER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String URL = "http://travel/api/travels?managerId=" + MANAGER;

    private MockRestServiceServer server;
    private TravelApi travels;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = new RemoteClientsConfig().loadBalancedRestClientBuilder();
        server = MockRestServiceServer.bindTo(builder).build();
        travels = RemoteClientsConfig.client(builder, "http://travel", "travel", TravelApi.class);
        Jwt jwt = new Jwt("caller-token", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "RS256"),
                Map.of("sub", "admin"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readsTheListIgnoresOtherFieldsAndForwardsTheToken() {
        server.expect(requestTo(URL)).andExpect(header("Authorization", "Bearer caller-token"))
                .andRespond(withSuccess("""
                        [{"id":"22222222-2222-2222-2222-222222222222","title":"Alps","capacity":5},
                         {"id":"33333333-3333-3333-3333-333333333333","title":"Fes","capacity":9}]""",
                        MediaType.APPLICATION_JSON));

        assertThat(travels.byManager(MANAGER)).hasSize(2);
        server.verify();
    }

    @Test
    void notFoundGivesUnavailable() {
        server.expect(requestTo(URL)).andRespond(withResourceNotFound());

        assertThatThrownBy(() -> travels.byManager(MANAGER)).isInstanceOf(DependencyUnavailableException.class);
    }

    @Test
    void serverErrorGivesUnavailable() {
        server.expect(requestTo(URL)).andRespond(withServerError());

        assertThatThrownBy(() -> travels.byManager(MANAGER)).isInstanceOf(DependencyUnavailableException.class)
                .hasMessageStartingWith("The travel service is not available");
    }

    @Test
    void noAnswerGivesUnavailable() {
        server.expect(requestTo(URL)).andRespond(withException(new ConnectException("Connection refused")));

        assertThatThrownBy(() -> travels.byManager(MANAGER)).isInstanceOf(DependencyUnavailableException.class)
                .hasCauseInstanceOf(IOException.class);
    }
}
