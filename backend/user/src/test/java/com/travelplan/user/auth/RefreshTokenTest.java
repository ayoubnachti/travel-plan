package com.travelplan.user.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.user.account.Role;
import com.travelplan.user.account.User;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RefreshTokenTest {

    private final User user = new User("admin", "admin@travel-plan.local", "Administrator", "{bcrypt}hash", Role.ADMIN);
    private final Instant now = Instant.parse("2026-12-10T12:00:00Z");

    @Test
    void activeBeforeExpiryAndNotRevoked() {
        RefreshToken token = new RefreshToken(user, "a".repeat(64), now.plusSeconds(60));

        assertThat(token.isActive(now)).isTrue();
    }

    @Test
    void inactiveAtAndAfterExpiry() {
        RefreshToken token = new RefreshToken(user, "a".repeat(64), now);

        assertThat(token.isActive(now)).isFalse();
        assertThat(token.isActive(now.plusSeconds(1))).isFalse();
    }

    @Test
    void revokeIsFinalAndKeepsTheFirstTime() {
        RefreshToken token = new RefreshToken(user, "a".repeat(64), now.plusSeconds(60));

        token.revoke(now);
        token.revoke(now.plusSeconds(30));

        assertThat(token.isActive(now)).isFalse();
        assertThat(token.getRevokedAt()).isEqualTo(now);
    }
}
