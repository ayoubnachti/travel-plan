package com.travelplan.user.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelplan.user.client.DependencyUnavailableException;
import com.travelplan.user.security.TestSecurity;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Every status of the users API (ADR-020): 200/201/204, 400, 401, 403, 404,
 * 409. The service is mocked; its rules are tested in UserServiceTest.
 */
@WebMvcTest(controllers = UserController.class, properties = {"spring.cloud.vault.enabled=false",
        "spring.config.on-not-found=ignore"})
@Import(TestSecurity.class)
class UserControllerTest {

    /** Subject of every TestSecurity token. */
    private static final UUID CURRENT_ADMIN = UUID.fromString("8b0d3f2e-5d55-4c39-9f5c-0d6f3c1f1a11");

    private static final String VALID_CREATE = """
            {"username":"Traveler1","email":"t1@example.com","fullName":"Traveler One",
             "password":"long-enough-pass","role":"TRAVELER"}""";
    private static final String VALID_UPDATE = """
            {"email":"new@example.com","fullName":"New Name","role":"TRAVEL_MANAGER"}""";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UserService userService;

    private final User traveler = new User("traveler1", "t1@example.com", "Traveler One", "{bcrypt}hash",
            Role.TRAVELER);

    // --- create

    @Test
    void createGives201WithLocationAndNoPasswordHash() throws Exception {
        given(userService.create(any())).willReturn(traveler);

        admin(post("/api/users").content(VALID_CREATE)).andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/users/" + traveler.getId()))
                .andExpect(jsonPath("$.id").value(traveler.getId().toString()))
                .andExpect(jsonPath("$.username").value("traveler1"))
                .andExpect(jsonPath("$.email").value("t1@example.com")).andExpect(jsonPath("$.role").value("TRAVELER"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist()).andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    void createWithInvalidFieldsGives400() throws Exception {
        String[] bodies = {
                // username too short, bad characters, blank email, invalid email
                VALID_CREATE.replace("\"Traveler1\"", "\"ab\""), VALID_CREATE.replace("\"Traveler1\"", "\"bad name!\""),
                VALID_CREATE.replace("\"t1@example.com\"", "\"\""),
                VALID_CREATE.replace("\"t1@example.com\"", "\"not-an-email\""),
                // full name blank, password too short / too long, role missing
                VALID_CREATE.replace("\"Traveler One\"", "\"  \""),
                VALID_CREATE.replace("\"long-enough-pass\"", "\"short\""),
                VALID_CREATE.replace("\"long-enough-pass\"", "\"" + "x".repeat(73) + "\""),
                VALID_CREATE.replace(",\"role\":\"TRAVELER\"", "")};
        for (String body : bodies) {
            expectProblem(admin(post("/api/users").content(body)), 400);
        }
    }

    @Test
    void unknownRoleOrBrokenJsonGives400() throws Exception {
        expectProblem(admin(post("/api/users").content(VALID_CREATE.replace("TRAVELER", "ROOT"))), 400);
        expectProblem(admin(post("/api/users").content("{not json")), 400);
    }

    @Test
    void duplicateGives409WithTheServiceMessage() throws Exception {
        given(userService.create(any())).willThrow(new UserConflictException("Username 'traveler1' is already taken."));

        expectProblem(admin(post("/api/users").content(VALID_CREATE)), 409)
                .andExpect(jsonPath("$.detail").value("Username 'traveler1' is already taken."));
    }

    @Test
    void uniqueConstraintRaceGives409() throws Exception {
        given(userService.create(any())).willThrow(new DataIntegrityViolationException("users_email_key"));

        expectProblem(admin(post("/api/users").content(VALID_CREATE)), 409)
                .andExpect(jsonPath("$.detail").value("The username or email is already used by another account."));
    }

    @Test
    void passwordOver72BytesGives400() throws Exception {
        given(userService.create(any())).willThrow(new InvalidPasswordException("Password is longer than 72 bytes."));

        expectProblem(admin(post("/api/users").content(VALID_CREATE)), 400);
    }

    // --- list

    @Test
    void listUsesDefaultsAndSortsByUsername() throws Exception {
        given(userService.list(any(), any())).willReturn(new PageImpl<>(List.of(traveler), PageRequest.of(0, 20), 1));

        admin(get("/api/users")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].username").value("traveler1")).andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20)).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1));

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(userService).list(eq(null), pageable.capture());
        assertPageable(pageable.getValue(), 0, 20);
    }

    @Test
    void listPassesTheRoleFilterAndPage() throws Exception {
        given(userService.list(any(), any())).willReturn(new PageImpl<>(List.of(), PageRequest.of(2, 5), 0));

        admin(get("/api/users").param("role", "TRAVELER").param("page", "2").param("size", "5"))
                .andExpect(status().isOk());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(userService).list(eq(Role.TRAVELER), pageable.capture());
        assertPageable(pageable.getValue(), 2, 5);
    }

    @Test
    void badListParametersGive400() throws Exception {
        expectProblem(admin(get("/api/users").param("role", "ROOT")), 400);
        expectProblem(admin(get("/api/users").param("page", "-1")), 400);
        expectProblem(admin(get("/api/users").param("size", "0")), 400);
        expectProblem(admin(get("/api/users").param("size", "101")), 400);
        expectProblem(admin(get("/api/users").param("page", "abc")), 400);
    }

    // --- get

    @Test
    void getGives200() throws Exception {
        given(userService.get(traveler.getId())).willReturn(traveler);

        admin(get("/api/users/" + traveler.getId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Traveler One"));
    }

    @Test
    void unknownIdGives404() throws Exception {
        UUID id = UUID.randomUUID();
        given(userService.get(id)).willThrow(new UserNotFoundException(id));

        expectProblem(admin(get("/api/users/" + id)), 404);
    }

    @Test
    void idThatIsNotAUuidGives400() throws Exception {
        expectProblem(admin(get("/api/users/not-a-uuid")), 400);
    }

    // --- names

    @Test
    void everyRoleCanLookUpNamesAndSeesNoPrivateField() throws Exception {
        UUID unknown = UUID.randomUUID();
        given(userService.findAll(List.of(traveler.getId(), unknown))).willReturn(List.of(traveler));

        for (String role : new String[]{"TRAVELER", "TRAVEL_MANAGER", "ADMIN"}) {
            mvc.perform(get("/api/users/names").param("ids", traveler.getId() + "," + unknown).header("Authorization",
                    "Bearer " + TestSecurity.token(role))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].id").value(traveler.getId().toString()))
                    .andExpect(jsonPath("$[0].fullName").value("Traveler One"))
                    .andExpect(jsonPath("$[0].role").value("TRAVELER")).andExpect(jsonPath("$[0].email").doesNotExist())
                    .andExpect(jsonPath("$[0].username").doesNotExist());
        }
    }

    @Test
    void namesAcceptFiftyIdsAtMost() throws Exception {
        given(userService.findAll(any())).willReturn(List.of());
        String id = UUID.randomUUID().toString();

        admin(get("/api/users/names").param("ids", String.join(",", Collections.nCopies(50, id))))
                .andExpect(status().isOk());
        expectProblem(admin(get("/api/users/names").param("ids", String.join(",", Collections.nCopies(51, id)))), 400);
    }

    @Test
    void badIdsGive400() throws Exception {
        String id = UUID.randomUUID().toString();
        expectProblem(admin(get("/api/users/names")), 400);
        expectProblem(admin(get("/api/users/names").param("ids", "")), 400);
        expectProblem(admin(get("/api/users/names").param("ids", id + ",not-a-uuid")), 400);
        expectProblem(admin(get("/api/users/names").param("ids", id + ",," + id)), 400);
    }

    // --- update

    @Test
    void updateGives200() throws Exception {
        given(userService.update(eq(traveler.getId()), any())).willReturn(traveler);

        admin(put("/api/users/" + traveler.getId()).content(VALID_UPDATE)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(traveler.getId().toString()));
    }

    @Test
    void updateWithInvalidFieldsGives400() throws Exception {
        UUID id = traveler.getId();
        expectProblem(admin(put("/api/users/" + id).content(VALID_UPDATE.replace("new@example.com", "nope"))), 400);
        expectProblem(admin(put("/api/users/" + id).content(VALID_UPDATE.replace("}", ",\"password\":\"short\"}"))),
                400);
    }

    @Test
    void lastAdminDemotedGives409() throws Exception {
        given(userService.update(eq(traveler.getId()), any()))
                .willThrow(new UserConflictException("The last ADMIN can't lose the ADMIN role."));

        expectProblem(admin(put("/api/users/" + traveler.getId()).content(VALID_UPDATE)), 409);
    }

    @Test
    void concurrentEditGives409() throws Exception {
        given(userService.update(eq(traveler.getId()), any()))
                .willThrow(new ObjectOptimisticLockingFailureException(User.class, traveler.getId()));

        expectProblem(admin(put("/api/users/" + traveler.getId()).content(VALID_UPDATE)), 409);
    }

    @Test
    void updateUnknownIdGives404() throws Exception {
        UUID id = UUID.randomUUID();
        given(userService.update(eq(id), any())).willThrow(new UserNotFoundException(id));

        expectProblem(admin(put("/api/users/" + id).content(VALID_UPDATE)), 404);
    }

    // --- delete

    @Test
    void deleteGives204AndPassesTheCallersId() throws Exception {
        admin(delete("/api/users/" + traveler.getId())).andExpect(status().isNoContent());

        verify(userService).delete(traveler.getId(), CURRENT_ADMIN);
    }

    @Test
    void deleteBlockedGives409() throws Exception {
        willThrow(new UserConflictException("You can't delete your own account.")).given(userService)
                .delete(CURRENT_ADMIN, CURRENT_ADMIN);

        expectProblem(admin(delete("/api/users/" + CURRENT_ADMIN)), 409)
                .andExpect(jsonPath("$.detail").value("You can't delete your own account."));
    }

    @Test
    void deleteUnknownIdGives404() throws Exception {
        UUID id = UUID.randomUUID();
        willThrow(new UserNotFoundException(id)).given(userService).delete(id, CURRENT_ADMIN);

        expectProblem(admin(delete("/api/users/" + id)), 404);
    }

    @Test
    void travelServiceDownGives503() throws Exception {
        willThrow(new DependencyUnavailableException("travel", null)).given(userService).delete(traveler.getId(),
                CURRENT_ADMIN);

        expectProblem(admin(delete("/api/users/" + traveler.getId())), 503).andExpect(jsonPath("$.detail")
                .value("The travel service is not available right now. Try again in a few seconds."));
    }

    // --- security (ADR-013): ADMIN only, except the names lookup

    @Test
    void noTokenGives401() throws Exception {
        expectProblem(mvc.perform(get("/api/users")), 401);
        expectProblem(mvc.perform(get("/api/users/names").param("ids", traveler.getId().toString())), 401);
        expectProblem(mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON).content(VALID_CREATE)),
                401);
    }

    @Test
    void otherRolesGive403() throws Exception {
        for (String role : new String[]{"TRAVELER", "TRAVEL_MANAGER"}) {
            String token = TestSecurity.token(role);
            expectProblem(mvc.perform(get("/api/users").header("Authorization", "Bearer " + token)), 403);
            expectProblem(mvc.perform(get("/api/users/" + traveler.getId()).header("Authorization", "Bearer " + token)),
                    403);
            expectProblem(
                    mvc.perform(delete("/api/users/" + traveler.getId()).header("Authorization", "Bearer " + token)),
                    403);
        }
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

    private static void assertPageable(Pageable pageable, int page, int size) {
        assertThat(pageable.getPageNumber()).isEqualTo(page);
        assertThat(pageable.getPageSize()).isEqualTo(size);
        assertThat(pageable.getSort()).isEqualTo(Sort.by("username"));
    }
}
