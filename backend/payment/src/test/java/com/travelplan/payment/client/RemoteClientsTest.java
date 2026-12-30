package com.travelplan.payment.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.travelplan.payment.client.TravelApi.TravelInfo;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.time.Instant;
import java.time.LocalDate;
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
 * travel service: fields read, caller's token sent, 404, 5xx and no answer.
 */
class RemoteClientsTest {

    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String URL = "http://travel/api/travels/" + ID;

    private MockRestServiceServer server;
    private TravelApi travels;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = new RemoteClientsConfig().loadBalancedRestClientBuilder();
        server = MockRestServiceServer.bindTo(builder).build();
        travels = RemoteClientsConfig.client(builder, "http://travel", "travel", TravelApi.class);
        Jwt jwt = new Jwt("caller-token", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "RS256"),
                Map.of("sub", "traveler"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readsTheFieldsPaymentNeedsIgnoresOtherFieldsAndForwardsTheToken() {
        server.expect(requestTo(URL)).andExpect(header("Authorization", "Bearer caller-token"))
                .andRespond(withSuccess("""
                        {"id":"%s","title":"Alps","startDate":"2027-01-10","endDate":"2027-01-15",
                         "durationDays":6,"capacity":5,"managerId":"c1a5d7f0-2b3c-4d5e-8f90-a1b2c3d4e5f6",
                         "version":3,"price":499.00,"destinations":[]}""".formatted(ID), MediaType.APPLICATION_JSON));

        TravelInfo travel = travels.get(ID);

        assertThat(travel).isEqualTo(new TravelInfo(ID, LocalDate.of(2027, 1, 10), new BigDecimal("499.00")));
        server.verify();
    }

    @Test
    void missingPriceIsZero() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"id":"%s","startDate":"2027-01-10"}""".formatted(ID), MediaType.APPLICATION_JSON));

        TravelInfo travel = travels.get(ID);

        assertThat(travel.price()).isNull();
        assertThat(travel.priceOrZero()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void notFoundGives404Exception() {
        server.expect(requestTo(URL)).andRespond(withResourceNotFound());

        assertThatThrownBy(() -> travels.get(ID)).isInstanceOf(RemoteNotFoundException.class)
                .hasMessage("No travel with id " + ID + ".");
    }

    @Test
    void serverErrorGivesUnavailable() {
        server.expect(requestTo(URL)).andRespond(withServerError());

        assertThatThrownBy(() -> travels.get(ID)).isInstanceOf(DependencyUnavailableException.class)
                .hasMessageStartingWith("The travel service is not available");
    }

    @Test
    void noAnswerGivesUnavailable() {
        server.expect(requestTo(URL)).andRespond(withException(new ConnectException("Connection refused")));

        assertThatThrownBy(() -> travels.get(ID)).isInstanceOf(DependencyUnavailableException.class)
                .hasCauseInstanceOf(IOException.class);
    }
}
