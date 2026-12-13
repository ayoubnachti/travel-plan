package com.travelplan.user.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

class AdminSeederTest {

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    @Test
    void createsTheAdminWithAHashedPasswordWhenNoneExists() {
        given(users.existsByRole(Role.ADMIN)).willReturn(false);

        seeder("admin", "from-vault").run(null);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getUsername()).isEqualTo("admin");
        assertThat(saved.getValue().getRole()).isEqualTo(Role.ADMIN);
        assertThat(saved.getValue().getEmail()).isEqualTo("admin@travel-plan.local");
        assertThat(saved.getValue().getFullName()).isEqualTo("Administrator");
        assertThat(saved.getValue().getPasswordHash()).startsWith("{bcrypt}").doesNotContain("from-vault");
        assertThat(encoder.matches("from-vault", saved.getValue().getPasswordHash())).isTrue();
    }

    @Test
    void doesNothingWhenAnAdminExists() {
        given(users.existsByRole(Role.ADMIN)).willReturn(true);

        seeder("admin", "from-vault").run(null);

        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void otherReplicaWinningTheRaceIsNotAnError() {
        given(users.existsByRole(Role.ADMIN)).willReturn(false);
        given(users.saveAndFlush(any())).willThrow(new DataIntegrityViolationException("users_username_key"));

        assertThatCode(() -> seeder("admin", "from-vault").run(null)).doesNotThrowAnyException();
    }

    @Test
    void missingVaultSecretFailsWithAClearMessage() {
        given(users.existsByRole(Role.ADMIN)).willReturn(false);

        assertThatThrownBy(() -> seeder("admin", "").run(null)).hasMessageContaining("secret/user/admin");
    }

    private AdminSeeder seeder(String username, String password) {
        return new AdminSeeder(users, encoder, new AdminProperties(username, password));
    }
}
