package com.travelplan.user.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.travelplan.user.account.Role;
import com.travelplan.user.account.User;
import com.travelplan.user.account.UserConflictException;
import com.travelplan.user.account.UserDtos.SignUpRequest;
import com.travelplan.user.account.UserRepository;
import com.travelplan.user.account.UserService;
import com.travelplan.user.token.AccessToken;
import com.travelplan.user.token.AccessTokenIssuer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

class AuthServiceTest {

    private static final PasswordEncoder ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private static final String ADMIN_HASH = ENCODER.encode("correct-password");

    private final Instant now = Instant.parse("2026-12-10T12:00:00Z");
    private final UserService userService = mock(UserService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final AccessTokenIssuer issuer = mock(AccessTokenIssuer.class);
    private final User admin = new User("admin", "admin@travel-plan.local", "Administrator", ADMIN_HASH, Role.ADMIN);
    private AuthService service;

    @BeforeEach
    void setUp() {
        AuthProperties properties = new AuthProperties(Duration.ofDays(7), true);
        service = new AuthService(userService, users, refreshTokens, ENCODER, issuer, properties,
                Clock.fixed(now, ZoneOffset.UTC));
        given(issuer.issue(any())).willReturn(new AccessToken("access.jwt", now.plusSeconds(900)));
    }

    @Test
    void registerCreatesTheAccountAndStartsItsSession() {
        SignUpRequest request = new SignUpRequest("salma", "salma@example.com", "Salma Idrissi", "long-enough-pass");
        User salma = new User("salma", "salma@example.com", "Salma Idrissi", "{bcrypt}s", Role.TRAVELER);
        given(userService.signUp(request)).willReturn(salma);

        Session session = service.register(request);

        verify(issuer).issue(salma);
        assertThat(session.accessToken().value()).isEqualTo("access.jwt");
        RefreshToken saved = savedToken();
        assertThat(saved.getUser()).isSameAs(salma);
        assertThat(saved.getTokenHash()).isEqualTo(AuthService.hash(session.refreshToken()));
    }

    @Test
    void refusedSignUpStartsNoSession() {
        SignUpRequest request = new SignUpRequest("admin", "a@example.com", "Someone", "long-enough-pass");
        given(userService.signUp(request)).willThrow(new UserConflictException("Username 'admin' is already taken."));

        assertThatThrownBy(() -> service.register(request)).isInstanceOf(UserConflictException.class);
        verify(refreshTokens, never()).save(any());
    }

    @Test
    void loginWithTheRightPasswordStartsASessionAndStoresOnlyTheHash() {
        given(users.findByUsername("admin")).willReturn(Optional.of(admin));

        Session session = service.login("Admin", "correct-password");

        assertThat(session.accessToken().value()).isEqualTo("access.jwt");
        assertThat(session.refreshTokenExpiresAt()).isEqualTo(now.plus(Duration.ofDays(7)));
        assertThat(session.issuedAt()).isEqualTo(now);
        RefreshToken saved = savedToken();
        assertThat(saved.getTokenHash()).hasSize(64).isEqualTo(AuthService.hash(session.refreshToken()))
                .isNotEqualTo(session.refreshToken());
        assertThat(saved.getUser()).isSameAs(admin);
    }

    @Test
    void wrongPasswordAndUnknownUserGiveTheSameError() {
        given(users.findByUsername("admin")).willReturn(Optional.of(admin));
        given(users.findByUsername("nobody")).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.login("admin", "wrong")).isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Invalid username or password.");
        assertThatThrownBy(() -> service.login("nobody", "wrong")).isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Invalid username or password.");
        verify(refreshTokens, never()).save(any());
    }

    @Test
    void refreshRevokesTheUsedTokenAndIssuesANewOne() {
        RefreshToken used = new RefreshToken(admin, AuthService.hash("old"), now.plusSeconds(60));
        given(refreshTokens.findByTokenHashForUpdate(AuthService.hash("old"))).willReturn(Optional.of(used));

        Session session = service.refresh("old");

        assertThat(used.getRevokedAt()).isEqualTo(now);
        assertThat(session.refreshToken()).isNotEqualTo("old");
        assertThat(savedToken().getTokenHash()).isEqualTo(AuthService.hash(session.refreshToken()));
    }

    @Test
    void reusedTokenEndsEverySessionOfItsUser() {
        RefreshToken used = new RefreshToken(admin, AuthService.hash("old"), now.plusSeconds(60));
        used.revoke(now.minusSeconds(5));
        given(refreshTokens.findByTokenHashForUpdate(AuthService.hash("old"))).willReturn(Optional.of(used));

        assertThatThrownBy(() -> service.refresh("old")).isInstanceOf(InvalidRefreshTokenException.class);
        verify(refreshTokens).revokeAllForUser(admin.getId(), now);
        verify(refreshTokens, never()).save(any());
    }

    @Test
    void expiredUnknownOrMissingTokenIsRefused() {
        RefreshToken expired = new RefreshToken(admin, AuthService.hash("expired"), now);
        given(refreshTokens.findByTokenHashForUpdate(AuthService.hash("expired"))).willReturn(Optional.of(expired));
        given(refreshTokens.findByTokenHashForUpdate(AuthService.hash("unknown"))).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("expired")).isInstanceOf(InvalidRefreshTokenException.class);
        assertThatThrownBy(() -> service.refresh("unknown")).isInstanceOf(InvalidRefreshTokenException.class);
        assertThatThrownBy(() -> service.refresh(null)).isInstanceOf(InvalidRefreshTokenException.class);
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void logoutRevokesTheTokenAndIgnoresAMissingOne() {
        RefreshToken active = new RefreshToken(admin, AuthService.hash("t"), now.plusSeconds(60));
        given(refreshTokens.findByTokenHashForUpdate(AuthService.hash("t"))).willReturn(Optional.of(active));

        service.logout("t");
        service.logout(null);

        assertThat(active.getRevokedAt()).isEqualTo(now);
    }

    private RefreshToken savedToken() {
        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokens).save(captor.capture());
        return captor.getValue();
    }
}
