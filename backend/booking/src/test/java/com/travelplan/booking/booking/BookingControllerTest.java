package com.travelplan.booking.booking;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.booking.client.DependencyUnavailableException;
import com.travelplan.booking.client.RemoteNotFoundException;
import com.travelplan.booking.security.TestSecurity;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Every status of the bookings API (ADR-020): 200/201/204, 400, 401, 403, 404,
 * 409, 503. The service is mocked; its rules are tested in BookingServiceTest
 * and BookingWriterTest.
 */
@WebMvcTest(controllers = BookingController.class, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class BookingControllerTest {

    private static final UUID TRAVEL = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String VALID_ADD = "{\"travelId\":\"" + TRAVEL + "\",\"userId\":\"" + USER + "\"}";
    private static final String SUBSCRIBE = "{\"travelId\":\"" + TRAVEL + "\"}";
    /** The {@code sub} of every TestSecurity token. */
    private static final UUID CALLER = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11");
    private static final Caller ADMIN = new Caller(CALLER, "ADMIN");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private BookingService service;

    private final Booking booking = new Booking(TRAVEL, USER);

    // --- add

    @Test
    void addGives201WithLocation() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER)).willReturn(booking);

        admin(post("/api/bookings").content(VALID_ADD)).andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/bookings/" + booking.getId()))
                .andExpect(jsonPath("$.id").value(booking.getId().toString()))
                .andExpect(jsonPath("$.travelId").value(TRAVEL.toString()))
                .andExpect(jsonPath("$.userId").value(USER.toString()))
                .andExpect(jsonPath("$.status").value("CONFIRMED")).andExpect(jsonPath("$.amountPaid").value(0))
                .andExpect(jsonPath("$.paidWith").isEmpty()).andExpect(jsonPath("$.paymentId").isEmpty())
                .andExpect(jsonPath("$.cancelledAt").isEmpty());
    }

    /** Without userId: subscribe myself, as the token's user, whatever the role. */
    @Test
    void subscribeMyselfPassesTheCallerFromTheToken() throws Exception {
        for (String role : List.of("TRAVELER", "TRAVEL_MANAGER", "ADMIN")) {
            Booking mine = new Booking(TRAVEL, CALLER);
            given(service.add(new Caller(CALLER, role), TRAVEL, null)).willReturn(mine);

            as(role, post("/api/bookings").content(SUBSCRIBE)).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.userId").value(CALLER.toString()));
        }
    }

    @Test
    void userIdFromSomeoneWhoIsNotAdminGives403() throws Exception {
        Caller traveler = new Caller(CALLER, "TRAVELER");
        given(service.add(traveler, TRAVEL, USER))
                .willThrow(new BookingForbiddenException("Only an ADMIN can add another traveler."));

        expectProblem(as("TRAVELER", post("/api/bookings").content(VALID_ADD)), 403)
                .andExpect(jsonPath("$.detail").value("Only an ADMIN can add another traveler."));
    }

    @Test
    void missingOrBadFieldsGive400() throws Exception {
        String[] bodies = {"{\"userId\":\"" + USER + "\"}", VALID_ADD.replace(TRAVEL.toString(), "not-a-uuid"),
                "{not json"};
        for (String body : bodies) {
            expectProblem(admin(post("/api/bookings").content(body)), 400);
        }
    }

    @Test
    void unknownTravelGives404() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER)).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 404)
                .andExpect(jsonPath("$.detail").value("No travel with id " + TRAVEL + "."));
    }

    @Test
    void unknownUserGives404() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER)).willThrow(new RemoteNotFoundException("user", USER.toString()));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 404)
                .andExpect(jsonPath("$.detail").value("No user with id " + USER + "."));
    }

    @Test
    void fullTravelGives409WithTheServiceMessage() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER))
                .willThrow(new BookingConflictException("This travel is full (capacity 5)."));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 409)
                .andExpect(jsonPath("$.detail").value("This travel is full (capacity 5)."));
    }

    @Test
    void uniqueConstraintGives409() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER))
                .willThrow(new DataIntegrityViolationException("bookings_active_travel_user_key"));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 409)
                .andExpect(jsonPath("$.detail").value("This traveler is already subscribed to this travel."));
    }

    @Test
    void travelServiceDownGives503() throws Exception {
        given(service.add(ADMIN, TRAVEL, USER))
                .willThrow(new DependencyUnavailableException("travel", new IllegalStateException("no instance")));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 503).andExpect(jsonPath("$.detail")
                .value("The travel service is not available right now. Try again in a few seconds."));
    }

    // --- get, list

    @Test
    void getGives200Or404() throws Exception {
        given(service.get(booking.getId())).willReturn(booking);
        admin(get("/api/bookings/" + booking.getId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(USER.toString()));

        UUID unknown = UUID.randomUUID();
        given(service.get(unknown)).willThrow(new BookingNotFoundException(unknown));
        expectProblem(admin(get("/api/bookings/" + unknown)), 404);
    }

    @Test
    void listForTravelGives200() throws Exception {
        given(service.listForTravel(TRAVEL)).willReturn(List.of(booking));

        admin(get("/api/bookings").param("travelId", TRAVEL.toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(booking.getId().toString()));
    }

    @Test
    void listWithoutOrWithBadTravelIdGives400() throws Exception {
        expectProblem(admin(get("/api/bookings")), 400);
        expectProblem(admin(get("/api/bookings").param("travelId", "abc")), 400);
    }

    // --- cancel

    @Test
    void cancelGives204ForEveryRoleWithTheCallerFromTheToken() throws Exception {
        for (String role : List.of("TRAVELER", "TRAVEL_MANAGER", "ADMIN")) {
            as(role, delete("/api/bookings/" + booking.getId())).andExpect(status().isNoContent());

            verify(service).cancel(new Caller(CALLER, role), booking.getId());
        }
    }

    @Test
    void cancelUnknownGives404() throws Exception {
        UUID unknown = UUID.randomUUID();
        willThrow(new BookingNotFoundException(unknown)).given(service).cancel(ADMIN, unknown);

        expectProblem(admin(delete("/api/bookings/" + unknown)), 404);
    }

    @Test
    void cancelNotYoursGives403AndTooLateGives409() throws Exception {
        Caller traveler = new Caller(CALLER, "TRAVELER");
        UUID other = UUID.randomUUID();
        willThrow(new BookingForbiddenException("This booking is not yours.")).given(service).cancel(traveler, other);
        willThrow(new BookingConflictException("Too late to cancel.")).given(service).cancel(traveler, booking.getId());

        expectProblem(as("TRAVELER", delete("/api/bookings/" + other)), 403);
        expectProblem(as("TRAVELER", delete("/api/bookings/" + booking.getId())), 409);
    }

    @Test
    void cancelWithABadIdGives400() throws Exception {
        expectProblem(admin(delete("/api/bookings/not-a-uuid")), 400);
    }

    // --- security

    @Test
    void noTokenGives401() throws Exception {
        expectProblem(mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(VALID_ADD)),
                401);
    }

    @Test
    void travelerTokenGives403() throws Exception {
        String token = TestSecurity.token("TRAVELER");
        expectProblem(mvc.perform(
                get("/api/bookings").param("travelId", TRAVEL.toString()).header("Authorization", "Bearer " + token)),
                403);
    }

    @Test
    void readRoutesStayAdminOnlyInPartA() throws Exception {
        for (String role : List.of("TRAVELER", "TRAVEL_MANAGER")) {
            expectProblem(as(role, get("/api/bookings/" + booking.getId())), 403);
        }
    }

    private ResultActions admin(MockHttpServletRequestBuilder request) throws Exception {
        return as("ADMIN", request);
    }

    private ResultActions as(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + TestSecurity.token(role))
                .contentType(MediaType.APPLICATION_JSON));
    }

    private static ResultActions expectProblem(ResultActions result, int status) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.status").value(status));
    }
}
