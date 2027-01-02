package com.travelplan.user.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.travelplan.user.account.UserDtos.CreateUserRequest;
import com.travelplan.user.account.UserDtos.SignUpRequest;
import com.travelplan.user.account.UserDtos.UpdateUserRequest;
import com.travelplan.user.auth.RefreshTokenRepository;
import com.travelplan.user.client.DependencyUnavailableException;
import com.travelplan.user.client.TravelApi;
import com.travelplan.user.client.TravelApi.TravelRef;
import com.travelplan.user.messaging.outbox.OutboxEventService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

/** The rules behind the 404s and 409s of the users API (ADR-015). */
class UserServiceTest {

    private static final PasswordEncoder ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    private final Instant now = Instant.parse("2026-12-13T12:00:00Z");
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final TravelApi travels = mock(TravelApi.class);
    private final OutboxEventService outbox = mock(OutboxEventService.class);
    private final UserService service = new UserService(users, refreshTokens, ENCODER, Clock.fixed(now, ZoneOffset.UTC),
            travels, outbox);

    private final User admin = new User("admin", "admin@travel-plan.local", "Administrator", "{bcrypt}a", Role.ADMIN);
    private final User otherAdmin = new User("admin2", "admin2@example.com", "Second Admin", "{bcrypt}b", Role.ADMIN);
    private final User traveler = new User("traveler1", "t1@example.com", "Traveler One", "{bcrypt}t", Role.TRAVELER);
    private final User manager = new User("manager1", "m1@example.com", "Manager One", "{bcrypt}m",
            Role.TRAVEL_MANAGER);

    @BeforeEach
    void saveReturnsItsArgument() {
        given(users.saveAndFlush(any())).willAnswer(call -> call.getArgument(0));
    }

    // --- create

    @Test
    void createStoresLowerCaseNamesAndAHash() {
        User created = service.create(new CreateUserRequest("Traveler1", " T1@Example.com ", " Traveler One ",
                "long-enough-pass", Role.TRAVELER));

        assertThat(created.getUsername()).isEqualTo("traveler1");
        assertThat(created.getEmail()).isEqualTo("t1@example.com");
        assertThat(created.getFullName()).isEqualTo("Traveler One");
        assertThat(created.getPasswordHash()).startsWith("{bcrypt}").doesNotContain("long-enough-pass");
        assertThat(ENCODER.matches("long-enough-pass", created.getPasswordHash())).isTrue();
        verify(users).saveAndFlush(created);
    }

    @Test
    void signUpAlwaysCreatesATravelerWithTheSameRulesAsCreate() {
        User created = service
                .signUp(new SignUpRequest("Salma", " Salma@Example.com ", " Salma Idrissi ", "long-enough-pass"));

        assertThat(created.getRole()).isEqualTo(Role.TRAVELER);
        assertThat(created.getUsername()).isEqualTo("salma");
        assertThat(created.getEmail()).isEqualTo("salma@example.com");
        assertThat(created.getFullName()).isEqualTo("Salma Idrissi");
        assertThat(ENCODER.matches("long-enough-pass", created.getPasswordHash())).isTrue();
        verify(users).saveAndFlush(created);
    }

    @Test
    void duplicateUsernameIs409() {
        given(users.existsByUsername("traveler1")).willReturn(true);

        CreateUserRequest request = createRequest("Traveler1", "new@example.com");

        assertThatThrownBy(() -> service.create(request)).isInstanceOf(UserConflictException.class)
                .hasMessageContaining("traveler1");
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void duplicateEmailIs409() {
        given(users.existsByEmail("t1@example.com")).willReturn(true);

        CreateUserRequest request = createRequest("someone", "T1@example.com");

        assertThatThrownBy(() -> service.create(request)).isInstanceOf(UserConflictException.class)
                .hasMessageContaining("t1@example.com");
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void passwordOver72BytesIsRejectedBeforeHashing() {
        // 40 characters, 80 bytes in UTF-8: passes @Size, too long for BCrypt.
        CreateUserRequest request = new CreateUserRequest("someone", "s@example.com", "Some One", "\u00e9".repeat(40),
                Role.TRAVELER);

        assertThatThrownBy(() -> service.create(request)).isInstanceOf(InvalidPasswordException.class);
        verify(users, never()).saveAndFlush(any());
    }

    // --- get

    @Test
    void unknownIdIs404() {
        UUID id = UUID.randomUUID();
        given(users.findById(id)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(id)).isInstanceOf(UserNotFoundException.class);
    }

    @Test
    void findAllReturnsTheUsersThatExist() {
        List<UUID> ids = List.of(traveler.getId(), UUID.randomUUID());
        given(users.findAllById(ids)).willReturn(List.of(traveler));

        assertThat(service.findAll(ids)).containsExactly(traveler);
    }

    // --- update

    @Test
    void updateChangesTheFieldsAndKeepsSessionsWithoutANewPassword() {
        given(users.findById(traveler.getId())).willReturn(Optional.of(traveler));

        service.update(traveler.getId(),
                new UpdateUserRequest(" New@Example.com", "New Name", null, Role.TRAVEL_MANAGER));

        assertThat(traveler.getEmail()).isEqualTo("new@example.com");
        assertThat(traveler.getFullName()).isEqualTo("New Name");
        assertThat(traveler.getRole()).isEqualTo(Role.TRAVEL_MANAGER);
        assertThat(traveler.getPasswordHash()).isEqualTo("{bcrypt}t");
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void newPasswordIsHashedAndEndsTheUsersSessions() {
        given(users.findById(traveler.getId())).willReturn(Optional.of(traveler));

        service.update(traveler.getId(),
                new UpdateUserRequest("t1@example.com", "Traveler One", "another-long-pass", Role.TRAVELER));

        assertThat(ENCODER.matches("another-long-pass", traveler.getPasswordHash())).isTrue();
        verify(refreshTokens).revokeAllForUser(traveler.getId(), now);
    }

    @Test
    void emailOfAnotherAccountIs409() {
        given(users.findById(traveler.getId())).willReturn(Optional.of(traveler));
        given(users.existsByEmailAndIdNot("admin@travel-plan.local", traveler.getId())).willReturn(true);

        UUID id = traveler.getId();
        UpdateUserRequest request = new UpdateUserRequest("admin@travel-plan.local", "X", null, Role.TRAVELER);

        assertThatThrownBy(() -> service.update(id, request)).isInstanceOf(UserConflictException.class);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void demotingTheLastAdminIs409() {
        given(users.findById(admin.getId())).willReturn(Optional.of(admin));
        given(users.findByRoleForUpdate(Role.ADMIN)).willReturn(List.of(admin));

        UUID id = admin.getId();
        UpdateUserRequest request = new UpdateUserRequest("admin@travel-plan.local", "Administrator", null,
                Role.TRAVELER);

        assertThatThrownBy(() -> service.update(id, request)).isInstanceOf(UserConflictException.class)
                .hasMessageContaining("last ADMIN");
        assertThat(admin.getRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    void demotingAnAdminIsFineWhenAnotherRemains() {
        given(users.findById(admin.getId())).willReturn(Optional.of(admin));
        given(users.findByRoleForUpdate(Role.ADMIN)).willReturn(List.of(admin, otherAdmin));

        service.update(admin.getId(),
                new UpdateUserRequest("admin@travel-plan.local", "Administrator", null, Role.TRAVELER));

        assertThat(admin.getRole()).isEqualTo(Role.TRAVELER);
    }

    // --- delete

    @Test
    void deletingYourOwnAccountIs409() {
        UUID id = admin.getId();

        assertThatThrownBy(() -> service.delete(id, id)).isInstanceOf(UserConflictException.class)
                .hasMessageContaining("own account");
        verify(users, never()).delete(any());
        verifyNoInteractions(outbox);
    }

    @Test
    void deletingTheLastAdminIs409() {
        given(users.findById(admin.getId())).willReturn(Optional.of(admin));
        given(users.findByRoleForUpdate(Role.ADMIN)).willReturn(List.of(admin));

        UUID id = admin.getId();
        UUID caller = UUID.randomUUID();

        assertThatThrownBy(() -> service.delete(id, caller)).isInstanceOf(UserConflictException.class)
                .hasMessageContaining("last ADMIN");
        verify(users, never()).delete(any());
        verifyNoInteractions(outbox);
    }

    @Test
    void deletingAnAdminIsFineWhenAnotherRemains() {
        given(users.findById(admin.getId())).willReturn(Optional.of(admin));
        given(users.findByRoleForUpdate(Role.ADMIN)).willReturn(List.of(admin, otherAdmin));

        service.delete(admin.getId(), otherAdmin.getId());

        verify(users).delete(admin);
    }

    @Test
    void deletingATravelerNeedsNoAdminLock() {
        given(users.findById(traveler.getId())).willReturn(Optional.of(traveler));

        service.delete(traveler.getId(), admin.getId());

        verify(users).delete(traveler);
        verify(users, never()).findByRoleForUpdate(any());
    }

    // --- TP-16 part 2b: user.deleted (ADR-005)

    @Test
    void deletingAUserRecordsUserDeletedBeforeTheDelete() {
        given(users.findById(traveler.getId())).willReturn(Optional.of(traveler));

        service.delete(traveler.getId(), admin.getId());

        InOrder order = inOrder(outbox, users);
        order.verify(outbox).recordUserDeleted(traveler.getId());
        order.verify(users).delete(traveler);
    }

    @Test
    void deletingAManagerOrAnAdminRecordsUserDeletedToo() {
        given(users.findById(manager.getId())).willReturn(Optional.of(manager));
        given(travels.byManager(manager.getId())).willReturn(List.of());
        given(users.findById(admin.getId())).willReturn(Optional.of(admin));
        given(users.findByRoleForUpdate(Role.ADMIN)).willReturn(List.of(admin, otherAdmin));

        service.delete(manager.getId(), otherAdmin.getId());
        service.delete(admin.getId(), otherAdmin.getId());

        verify(outbox).recordUserDeleted(manager.getId());
        verify(outbox).recordUserDeleted(admin.getId());
    }

    @Test
    void deletingAnUnknownIdIs404() {
        UUID id = UUID.randomUUID();
        given(users.findById(id)).willReturn(Optional.empty());

        UUID caller = admin.getId();

        assertThatThrownBy(() -> service.delete(id, caller)).isInstanceOf(UserNotFoundException.class);
        verifyNoInteractions(outbox);
    }

    // --- TP-110: delete my own account

    @Test
    void deletingMyOwnAccountRecordsUserDeletedBeforeTheDelete() {
        given(users.findById(traveler.getId())).willReturn(Optional.of(traveler));

        service.deleteOwnAccount(traveler.getId());

        InOrder order = inOrder(outbox, users);
        order.verify(outbox).recordUserDeleted(traveler.getId());
        order.verify(users).delete(traveler);
        verify(users, never()).findByRoleForUpdate(any());
        verifyNoInteractions(travels);
    }

    @Test
    void deletingMyOwnAccountAsTheLastAdminIs409() {
        given(users.findById(admin.getId())).willReturn(Optional.of(admin));
        given(users.findByRoleForUpdate(Role.ADMIN)).willReturn(List.of(admin));
        UUID id = admin.getId();

        assertThatThrownBy(() -> service.deleteOwnAccount(id)).isInstanceOf(UserConflictException.class)
                .hasMessageContaining("last ADMIN");
        verify(users, never()).delete(any());
        verifyNoInteractions(outbox);
    }

    @Test
    void deletingMyOwnAdminAccountIsFineWhenAnotherAdminRemains() {
        given(users.findById(admin.getId())).willReturn(Optional.of(admin));
        given(users.findByRoleForUpdate(Role.ADMIN)).willReturn(List.of(admin, otherAdmin));

        service.deleteOwnAccount(admin.getId());

        verify(outbox).recordUserDeleted(admin.getId());
        verify(users).delete(admin);
    }

    @Test
    void deletingMyOwnAccountAsAManagerWhoHasTravelsIs409() {
        given(users.findById(manager.getId())).willReturn(Optional.of(manager));
        given(travels.byManager(manager.getId())).willReturn(List.of(new TravelRef(UUID.randomUUID())));
        UUID id = manager.getId();

        assertThatThrownBy(() -> service.deleteOwnAccount(id)).isInstanceOf(UserConflictException.class)
                .hasMessageContaining("You still manage 1 travel(s)");
        verify(users, never()).delete(any());
        verifyNoInteractions(outbox);
    }

    @Test
    void deletingMyOwnAccountAsAManagerWithoutTravelsIsFine() {
        given(users.findById(manager.getId())).willReturn(Optional.of(manager));
        given(travels.byManager(manager.getId())).willReturn(List.of());

        service.deleteOwnAccount(manager.getId());

        verify(outbox).recordUserDeleted(manager.getId());
        verify(users).delete(manager);
    }

    @Test
    void deletingMyOwnAccountTwiceIs404() {
        UUID id = UUID.randomUUID();
        given(users.findById(id)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.deleteOwnAccount(id)).isInstanceOf(UserNotFoundException.class);
        verifyNoInteractions(outbox);
    }

    private static CreateUserRequest createRequest(String username, String email) {
        return new CreateUserRequest(username, email, "Some One", "long-enough-pass", Role.TRAVELER);
    }

    // --- TP-16 part 2: a TRAVEL_MANAGER with travels (ADR-015)

    @Test
    void deletingAManagerWhoHasTravelsIs409() {
        given(users.findById(manager.getId())).willReturn(Optional.of(manager));
        given(travels.byManager(manager.getId()))
                .willReturn(List.of(new TravelRef(UUID.randomUUID()), new TravelRef(UUID.randomUUID())));
        UUID id = manager.getId();
        UUID caller = admin.getId();

        assertThatThrownBy(() -> service.delete(id, caller)).isInstanceOf(UserConflictException.class)
                .hasMessageContaining("manage 2 travel(s)").hasMessageContaining("/api/travels/reassign");
        verify(users, never()).delete(any());
        verifyNoInteractions(outbox);
    }

    @Test
    void deletingAManagerWithoutTravelsIsFine() {
        given(users.findById(manager.getId())).willReturn(Optional.of(manager));
        given(travels.byManager(manager.getId())).willReturn(List.of());

        service.delete(manager.getId(), admin.getId());

        verify(users).delete(manager);
    }

    @Test
    void deletingAManagerWhileTravelIsDownChangesNothing() {
        given(users.findById(manager.getId())).willReturn(Optional.of(manager));
        given(travels.byManager(manager.getId())).willThrow(new DependencyUnavailableException("travel", null));
        UUID id = manager.getId();
        UUID caller = admin.getId();

        assertThatThrownBy(() -> service.delete(id, caller)).isInstanceOf(DependencyUnavailableException.class);
        verify(users, never()).delete(any());
        verifyNoInteractions(outbox);
    }

    @Test
    void demotingAManagerWhoHasTravelsIs409() {
        given(users.findById(manager.getId())).willReturn(Optional.of(manager));
        given(travels.byManager(manager.getId())).willReturn(List.of(new TravelRef(UUID.randomUUID())));
        UUID id = manager.getId();
        UpdateUserRequest request = new UpdateUserRequest("m1@example.com", "Manager One", null, Role.TRAVELER);

        assertThatThrownBy(() -> service.update(id, request)).isInstanceOf(UserConflictException.class)
                .hasMessageContaining("manage 1 travel(s)");
        assertThat(manager.getRole()).isEqualTo(Role.TRAVEL_MANAGER);
    }

    @Test
    void demotingAManagerWithoutTravelsIsFine() {
        given(users.findById(manager.getId())).willReturn(Optional.of(manager));
        given(travels.byManager(manager.getId())).willReturn(List.of());

        service.update(manager.getId(), new UpdateUserRequest("m1@example.com", "Manager One", null, Role.TRAVELER));

        assertThat(manager.getRole()).isEqualTo(Role.TRAVELER);
    }

    @Test
    void editingAManagerWhoStaysAManagerDoesNotAskTravel() {
        given(users.findById(manager.getId())).willReturn(Optional.of(manager));

        service.update(manager.getId(), new UpdateUserRequest("m1@example.com", "Renamed", null, Role.TRAVEL_MANAGER));

        verifyNoInteractions(travels);
        assertThat(manager.getFullName()).isEqualTo("Renamed");
    }

    @Test
    void deletingATravelerDoesNotAskTravel() {
        given(users.findById(traveler.getId())).willReturn(Optional.of(traveler));

        service.delete(traveler.getId(), admin.getId());

        verifyNoInteractions(travels);
    }
}
