package com.travelplan.travel.travel;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.travel.client.DependencyUnavailableException;
import com.travelplan.travel.client.RemoteNotFoundException;
import com.travelplan.travel.security.TestSecurity;
import com.travelplan.travel.service.TravelAccessDeniedException;
import com.travelplan.travel.service.TravelConflictException;
import com.travelplan.travel.service.TravelNotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(controllers = TravelController.class, properties = { "spring.cloud.vault.enabled=false",
                "spring.config.on-not-found=ignore" })
@Import(TestSecurity.class)
class TravelControllerTest {

        private static final UUID CURRENT_ADMIN = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11");

        private static final UUID TRAVEL_ID = UUID.fromString("a7f13c12-ec9a-4f1a-8d25-7e3f6a4c2b10");

        private static final UUID FROM = UUID.fromString("11111111-1111-1111-1111-111111111111");
        private static final UUID TO = UUID.fromString("22222222-2222-2222-2222-222222222222");
        private static final String REASSIGN = """
                        {"fromManagerId": "%s", "toManagerId": "%s"}""".formatted(FROM, TO);

        private static final String VALID_CREATE = """
                        {
                          "title": "Morocco Discovery",
                          "description": "A trip across Morocco",
                          "startDate": "2027-06-01",
                          "endDate": "2027-06-07",
                          "capacity": 20,
                          "price": 499.00,
                          "managerId": "8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11",
                          "destinations": [{"name": "Marrakech"}],
                          "activities": [{"type": "CULTURAL", "name": "Visit Medina"}],
                          "accommodations": [{"type": "HOTEL", "name": "Riad Atlas"}],
                          "transports": [{"type": "BUS", "name": "Private bus"}]
                        }
                        """;

        private static final String VALID_UPDATE = """
                        {
                          "title": "Updated Morocco Discovery",
                          "description": "Updated description",
                          "startDate": "2027-06-01",
                          "endDate": "2027-06-08",
                          "capacity": 25,
                          "price": 599.50,
                          "version": 0,
                          "managerId": "8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11",
                          "destinations": [{"name": "Fes"}],
                          "activities": [],
                          "accommodations": [],
                          "transports": []
                        }
                        """;

        @Autowired
        private MockMvc mvc;

        @MockitoBean
        private TravelService travelService;

        private final TravelDtos.TravelResponse travel = new TravelDtos.TravelResponse(TRAVEL_ID, "Morocco Discovery",
                        "A trip across Morocco", LocalDate.of(2027, 6, 1), LocalDate.of(2027, 6, 7), 7, 20,
                        new BigDecimal("499.00"), CURRENT_ADMIN, 0,
                        List.of(new TravelDtos.DestinationResponse(UUID.randomUUID(), "Marrakech")), List.of(),
                        List.of(),
                        List.of());

        @Test
        void createGives201AndUsesManagerIdFromRequest() throws Exception {
                given(travelService.create(any(), eq(CURRENT_ADMIN), eq("ADMIN"))).willReturn(travel);

                admin(post("/api/travels").content(VALID_CREATE)).andExpect(status().isCreated())
                                .andExpect(jsonPath("$.id").value(TRAVEL_ID.toString()))
                                .andExpect(jsonPath("$.title").value("Morocco Discovery"))
                                .andExpect(jsonPath("$.managerId").value(CURRENT_ADMIN.toString()))
                                .andExpect(jsonPath("$.price").value(499.00))
                                .andExpect(jsonPath("$.durationDays").value(7))
                                .andExpect(jsonPath("$.destinations[0].name").value("Marrakech"));

                verify(travelService).create(any(), eq(CURRENT_ADMIN), eq("ADMIN"));
        }

        @Test
        void createWithInvalidFieldsGives400() throws Exception {
                expectProblem(admin(post("/api/travels")
                                .content(VALID_CREATE.replace("\"capacity\": 20", "\"capacity\": 0"))),
                                400);

                expectProblem(
                                admin(post("/api/travels").content(
                                                VALID_CREATE.replace("\"destinations\": [{\"name\": \"Marrakech\"}]",
                                                                "\"destinations\": []"))),
                                400);

                expectProblem(admin(post("/api/travels")
                                .content(VALID_CREATE.replace("\"title\": \"Morocco Discovery\"",
                                                "\"title\": \"  \""))),
                                400);

                expectProblem(admin(
                                post("/api/travels").content(
                                                VALID_CREATE.replace("\"price\": 499.00,", "\"price\": 100000.01,"))),
                                400);
                expectProblem(
                                admin(post("/api/travels").content(
                                                VALID_CREATE.replace("\"price\": 499.00,", "\"price\": 1.001,"))),
                                400);

                expectProblem(admin(post("/api/travels").content("{not json")), 400);
        }

        @Test
        void adminMustProvideManagerId() throws Exception {
                given(travelService.create(any(), eq(CURRENT_ADMIN), eq("ADMIN")))
                                .willThrow(new IllegalArgumentException("managerId is required for ADMIN."));

                expectProblem(admin(
                                post("/api/travels").content(
                                                VALID_CREATE.replace("\"managerId\": \"" + CURRENT_ADMIN + "\",", ""))),
                                400);
        }

        @Test
        void createWithInvalidDateRangeGives400() throws Exception {
                given(travelService.create(any(), eq(CURRENT_ADMIN), eq("ADMIN")))
                                .willThrow(new IllegalArgumentException("End date must be on or after start date."));

                expectProblem(admin(post("/api/travels").content(VALID_CREATE.replace("2027-06-07", "2027-05-31"))),
                                400);
        }

        @Test
        void listGives200AndPassesOptionalManagerFilter() throws Exception {
                given(travelService.findAll(CURRENT_ADMIN, CURRENT_ADMIN, "ADMIN")).willReturn(List.of(travel));

                admin(get("/api/travels").param("managerId", CURRENT_ADMIN.toString())).andExpect(status().isOk())
                                .andExpect(jsonPath("$[0].id").value(TRAVEL_ID.toString()));

                verify(travelService).findAll(CURRENT_ADMIN, CURRENT_ADMIN, "ADMIN");
        }

        @Test
        void listWithoutManagerFilterGives200() throws Exception {
                given(travelService.findAll(null, CURRENT_ADMIN, "ADMIN")).willReturn(List.of());

                admin(get("/api/travels")).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());

                verify(travelService).findAll(null, CURRENT_ADMIN, "ADMIN");
        }

        @Test
        void invalidManagerFilterGives400() throws Exception {
                expectProblem(admin(get("/api/travels").param("managerId", "not-a-uuid")), 400);
        }

        @Test
        void managerCanRequestAnotherManagersTravelList() throws Exception {
                UUID anotherManager = UUID.randomUUID();

                given(travelService.findAll(anotherManager, CURRENT_ADMIN, "TRAVEL_MANAGER"))
                                .willReturn(List.of(travel));

                mvc.perform(get("/api/travels").param("managerId", anotherManager.toString())
                                .header("Authorization", "Bearer " + TestSecurity.token("TRAVEL_MANAGER")))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$[0].id").value(TRAVEL_ID.toString()));

                verify(travelService).findAll(anotherManager, CURRENT_ADMIN, "TRAVEL_MANAGER");
        }

        @Test
        void getGives200() throws Exception {
                given(travelService.findById(TRAVEL_ID)).willReturn(travel);

                admin(get("/api/travels/" + TRAVEL_ID)).andExpect(status().isOk())
                                .andExpect(jsonPath("$.id").value(TRAVEL_ID.toString()))
                                .andExpect(jsonPath("$.title").value("Morocco Discovery"));
        }

        @Test
        void unknownTravelGives404() throws Exception {
                given(travelService.findById(TRAVEL_ID)).willThrow(new TravelNotFoundException(TRAVEL_ID));

                expectProblem(admin(get("/api/travels/" + TRAVEL_ID)), 404);
        }

        @Test
        void invalidTravelIdGives400() throws Exception {
                expectProblem(admin(get("/api/travels/not-a-uuid")), 400);
        }

        @Test
        void upcomingPageValidationGives400() throws Exception {
                expectProblem(admin(get("/api/travels/upcoming").param("page", "-1")), 400);
                expectProblem(admin(get("/api/travels/upcoming").param("size", "101")), 400);
                expectProblem(admin(get("/api/travels/upcoming").param("size", "0")), 400);
        }

        @Test
        void updateGives200AndUsesManagerIdFromRequest() throws Exception {
                given(travelService.update(eq(TRAVEL_ID), any(), eq(CURRENT_ADMIN), eq("ADMIN"))).willReturn(travel);

                admin(put("/api/travels/" + TRAVEL_ID).content(VALID_UPDATE)).andExpect(status().isOk())
                                .andExpect(jsonPath("$.id").value(TRAVEL_ID.toString()));

                verify(travelService).update(eq(TRAVEL_ID), any(), eq(CURRENT_ADMIN), eq("ADMIN"));
        }

        @Test
        void updateWithInvalidFieldsGives400() throws Exception {
                expectProblem(admin(
                                put("/api/travels/" + TRAVEL_ID)
                                                .content(VALID_UPDATE.replace("\"version\": 0", "\"version\": null"))),
                                400);

                expectProblem(admin(
                                put("/api/travels/" + TRAVEL_ID)
                                                .content(VALID_UPDATE.replace("\"capacity\": 25", "\"capacity\": -1"))),
                                400);

                expectProblem(admin(put("/api/travels/" + TRAVEL_ID)
                                .content(VALID_UPDATE.replace("\"destinations\": [{\"name\": \"Fes\"}]",
                                                "\"destinations\": []"))),
                                400);

                expectProblem(admin(put("/api/travels/" + TRAVEL_ID)
                                .content(VALID_UPDATE.replace("\"price\": 599.50,", "\"price\": -0.01,"))), 400);
        }

        @Test
        void updateConflictGives409() throws Exception {
                given(travelService.update(eq(TRAVEL_ID), any(), eq(CURRENT_ADMIN), eq("ADMIN")))
                                .willThrow(new TravelConflictException("Travel was modified by another request."));

                expectProblem(admin(put("/api/travels/" + TRAVEL_ID).content(VALID_UPDATE)), 409);
        }

        @Test
        void updateUnknownTravelGives404() throws Exception {
                given(travelService.update(eq(TRAVEL_ID), any(), eq(CURRENT_ADMIN), eq("ADMIN")))
                                .willThrow(new TravelNotFoundException(TRAVEL_ID));

                expectProblem(admin(put("/api/travels/" + TRAVEL_ID).content(VALID_UPDATE)), 404);
        }

        @Test
        void managerOwnershipFailureGives403ProblemDetail() throws Exception {
                given(travelService.update(eq(TRAVEL_ID), any(), eq(CURRENT_ADMIN), eq("TRAVEL_MANAGER")))
                                .willThrow(new TravelAccessDeniedException("You don't have access to this travel."));

                expectProblem(mvc.perform(put("/api/travels/" + TRAVEL_ID)
                                .header("Authorization", "Bearer " + TestSecurity.token("TRAVEL_MANAGER"))
                                .contentType(MediaType.APPLICATION_JSON).content(VALID_UPDATE)), 403)
                                .andExpect(jsonPath("$.detail").value("You don't have access to this travel."));
        }

        @Test
        void noTokenGives401() throws Exception {
                expectProblem(mvc.perform(get("/api/travels")), 401);

                expectProblem(mvc.perform(
                                post("/api/travels").contentType(MediaType.APPLICATION_JSON).content(VALID_CREATE)),
                                401);
        }

        @Test
        void everyRoleCanReadTravels() throws Exception {
                given(travelService.findById(TRAVEL_ID)).willReturn(travel);

                for (String role : new String[] { "TRAVELER", "TRAVEL_MANAGER", "ADMIN" }) {
                        given(travelService.findAll(null, CURRENT_ADMIN, role)).willReturn(List.of(travel));
                        String token = TestSecurity.token(role);

                        mvc.perform(get("/api/travels").header("Authorization", "Bearer " + token))
                                        .andExpect(status().isOk())
                                        .andExpect(jsonPath("$[0].id").value(TRAVEL_ID.toString()));
                        mvc.perform(get("/api/travels/" + TRAVEL_ID).header("Authorization", "Bearer " + token))
                                        .andExpect(status().isOk())
                                        .andExpect(jsonPath("$.title").value("Morocco Discovery"));
                        mvc.perform(get("/api/travels/upcoming").header("Authorization", "Bearer " + token))
                                        .andExpect(status().isOk());
                }
        }

        @Test
        void managerCanReachTravelMutationsButTravelerCannot() throws Exception {
                given(travelService.create(any(), eq(CURRENT_ADMIN), eq("TRAVEL_MANAGER"))).willReturn(travel);
                given(travelService.update(eq(TRAVEL_ID), any(), eq(CURRENT_ADMIN), eq("TRAVEL_MANAGER")))
                                .willReturn(travel);

                String managerToken = TestSecurity.token("TRAVEL_MANAGER");
                mvc.perform(post("/api/travels").header("Authorization", "Bearer " + managerToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(VALID_CREATE.replace("\"managerId\": \"" + CURRENT_ADMIN + "\",", "")))
                                .andExpect(status().isCreated());
                mvc.perform(put("/api/travels/" + TRAVEL_ID).header("Authorization", "Bearer " + managerToken)
                                .contentType(MediaType.APPLICATION_JSON).content(VALID_UPDATE))
                                .andExpect(status().isOk());
                mvc.perform(delete("/api/travels/" + TRAVEL_ID).header("Authorization", "Bearer " + managerToken))
                                .andExpect(status().isNoContent());

                String travelerToken = TestSecurity.token("TRAVELER");
                expectProblem(mvc.perform(post("/api/travels").header("Authorization", "Bearer " + travelerToken)
                                .contentType(MediaType.APPLICATION_JSON).content(VALID_CREATE)), 403);
                expectProblem(mvc.perform(
                                put("/api/travels/" + TRAVEL_ID).header("Authorization", "Bearer " + travelerToken)
                                                .contentType(MediaType.APPLICATION_JSON).content(VALID_UPDATE)),
                                403);
                expectProblem(
                                mvc.perform(delete("/api/travels/" + TRAVEL_ID).header("Authorization",
                                                "Bearer " + travelerToken)),
                                403);
                verify(travelService).create(any(), eq(CURRENT_ADMIN), eq("TRAVEL_MANAGER"));
                verify(travelService).update(eq(TRAVEL_ID), any(), eq(CURRENT_ADMIN), eq("TRAVEL_MANAGER"));
                verify(travelService).delete(TRAVEL_ID, CURRENT_ADMIN, "TRAVEL_MANAGER");
                verify(travelService, never()).create(any(), any(), eq("TRAVELER"));
        }

        private ResultActions admin(MockHttpServletRequestBuilder request) throws Exception {
                return mvc.perform(request.header("Authorization", "Bearer " + TestSecurity.token("ADMIN"))
                                .contentType(MediaType.APPLICATION_JSON));
        }

        private static ResultActions expectProblem(ResultActions result, int expectedStatus) throws Exception {
                return result.andExpect(status().is(expectedStatus))
                                .andExpect(header().string("Content-Type",
                                                org.hamcrest.Matchers.containsString("application/problem+json")))
                                .andExpect(jsonPath("$.status").value(expectedStatus));
        }

        @Test
        void deleteGives204() throws Exception {
                admin(delete("/api/travels/" + TRAVEL_ID)).andExpect(status().isNoContent());

                verify(travelService).delete(TRAVEL_ID, CURRENT_ADMIN, "ADMIN");
        }

        @Test
        void deleteUnknownTravelGives404() throws Exception {
                doThrow(new TravelNotFoundException(TRAVEL_ID)).when(travelService).delete(TRAVEL_ID, CURRENT_ADMIN,
                                "ADMIN");

                expectProblem(admin(delete("/api/travels/" + TRAVEL_ID)), 404);
        }

        @Test
        void republishReturns202WithPublishedCount() throws Exception {
                given(travelService.republish()).willReturn(new TravelDtos.RepublishResponse(42));

                admin(post("/api/travels/republish")).andExpect(status().isAccepted())
                                .andExpect(jsonPath("$.published").value(42));
        }

        // --- TP-16: reassign and the manager check

        @Test
        void reassignGives200WithTheCount() throws Exception {
                given(travelService.reassign(new TravelDtos.ReassignRequest(FROM, TO)))
                                .willReturn(new TravelDtos.ReassignResponse(3));

                admin(post("/api/travels/reassign").content(REASSIGN)).andExpect(status().isOk())
                                .andExpect(jsonPath("$.reassigned").value(3));
        }

        @Test
        void reassignWithMissingOrInvalidIdsGives400() throws Exception {
                expectProblem(admin(post("/api/travels/reassign").content("{\"fromManagerId\": \"" + FROM + "\"}")),
                                400);
                expectProblem(admin(post("/api/travels/reassign").content(REASSIGN.replace(TO.toString(), "nope"))),
                                400);
        }

        @Test
        void reassignToTheSameManagerGives400() throws Exception {
                given(travelService.reassign(any()))
                                .willThrow(new IllegalArgumentException(
                                                "fromManagerId and toManagerId must be different."));

                expectProblem(admin(post("/api/travels/reassign").content(REASSIGN)), 400);
        }

        @Test
        void managerWhoIsNotATravelManagerGives409() throws Exception {
                given(travelService.reassign(any()))
                                .willThrow(new TravelConflictException("User '" + TO + "' is not a TRAVEL_MANAGER."));
                given(travelService.create(any(), eq(CURRENT_ADMIN), eq("ADMIN")))
                                .willThrow(new TravelConflictException(
                                                "User '" + CURRENT_ADMIN + "' is not a TRAVEL_MANAGER."));

                expectProblem(admin(post("/api/travels/reassign").content(REASSIGN)), 409);
                expectProblem(admin(post("/api/travels").content(VALID_CREATE)), 409);
        }

        @Test
        void unknownManagerGives404() throws Exception {
                given(travelService.reassign(any())).willThrow(new RemoteNotFoundException("user", TO.toString()));

                expectProblem(admin(post("/api/travels/reassign").content(REASSIGN)), 404)
                                .andExpect(jsonPath("$.detail").value("No user with id " + TO + "."));
        }

        @Test
        void userServiceDownGives503() throws Exception {
                given(travelService.create(any(), eq(CURRENT_ADMIN), eq("ADMIN")))
                                .willThrow(new DependencyUnavailableException("user", null));

                expectProblem(admin(post("/api/travels").content(VALID_CREATE)), 503);
        }

        @Test
        void reassignNeedsAdmin() throws Exception {
                expectProblem(
                                mvc.perform(post("/api/travels/reassign").contentType(MediaType.APPLICATION_JSON)
                                                .content(REASSIGN)),
                                401);
                expectProblem(mvc.perform(post("/api/travels/reassign").contentType(MediaType.APPLICATION_JSON)
                                .content(REASSIGN)
                                .header("Authorization", "Bearer " + TestSecurity.token("TRAVEL_MANAGER"))), 403);
                expectProblem(mvc.perform(post("/api/travels/republish").header("Authorization",
                                "Bearer " + TestSecurity.token("TRAVEL_MANAGER"))), 403);
        }
}
