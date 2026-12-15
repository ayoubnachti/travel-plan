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

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private BookingService service;

    private final Booking booking = new Booking(TRAVEL, USER);

    // --- add

    @Test
    void addGives201WithLocation() throws Exception {
        given(service.add(TRAVEL, USER)).willReturn(booking);

        admin(post("/api/bookings").content(VALID_ADD)).andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/bookings/" + booking.getId()))
                .andExpect(jsonPath("$.id").value(booking.getId().toString()))
                .andExpect(jsonPath("$.travelId").value(TRAVEL.toString()))
                .andExpect(jsonPath("$.userId").value(USER.toString()));
    }

    @Test
    void missingOrBadFieldsGive400() throws Exception {
        String[] bodies = {"{\"travelId\":\"" + TRAVEL + "\"}", "{\"userId\":\"" + USER + "\"}",
                VALID_ADD.replace(TRAVEL.toString(), "not-a-uuid"), "{not json"};
        for (String body : bodies) {
            expectProblem(admin(post("/api/bookings").content(body)), 400);
        }
    }

    @Test
    void unknownTravelGives404() throws Exception {
        given(service.add(TRAVEL, USER)).willThrow(new RemoteNotFoundException("travel", TRAVEL.toString()));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 404)
                .andExpect(jsonPath("$.detail").value("No travel with id " + TRAVEL + "."));
    }

    @Test
    void unknownUserGives404() throws Exception {
        given(service.add(TRAVEL, USER)).willThrow(new RemoteNotFoundException("user", USER.toString()));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 404)
                .andExpect(jsonPath("$.detail").value("No user with id " + USER + "."));
    }

    @Test
    void fullTravelGives409WithTheServiceMessage() throws Exception {
        given(service.add(TRAVEL, USER)).willThrow(new BookingConflictException("This travel is full (capacity 5)."));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 409)
                .andExpect(jsonPath("$.detail").value("This travel is full (capacity 5)."));
    }

    @Test
    void uniqueConstraintGives409() throws Exception {
        given(service.add(TRAVEL, USER)).willThrow(new DataIntegrityViolationException("bookings_travel_user_key"));

        expectProblem(admin(post("/api/bookings").content(VALID_ADD)), 409)
                .andExpect(jsonPath("$.detail").value("This traveler is already booked on this travel."));
    }

    @Test
    void travelServiceDownGives503() throws Exception {
        given(service.add(TRAVEL, USER))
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

    // --- remove

    @Test
    void removeGives204() throws Exception {
        admin(delete("/api/bookings/" + booking.getId())).andExpect(status().isNoContent());

        verify(service).remove(booking.getId());
    }

    @Test
    void removeUnknownGives404() throws Exception {
        UUID unknown = UUID.randomUUID();
        willThrow(new BookingNotFoundException(unknown)).given(service).remove(unknown);

        expectProblem(admin(delete("/api/bookings/" + unknown)), 404);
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

    private ResultActions admin(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + TestSecurity.token("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON));
    }

    private static ResultActions expectProblem(ResultActions result, int status) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(header().string("Content-Type", containsString("application/problem+json")))
                .andExpect(jsonPath("$.status").value(status));
    }
}
