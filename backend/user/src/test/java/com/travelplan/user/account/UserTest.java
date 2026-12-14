package com.travelplan.user.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class UserTest {

    @Test
    void newUserGetsAnIdTimestampsAndLowerCaseUsernameAndEmail() {
        User user = new User("Admin", "Admin@Travel-Plan.Local", "Administrator", "{bcrypt}hash", Role.ADMIN);

        assertThat(user.getId()).isNotNull();
        assertThat(user.getUsername()).isEqualTo("admin");
        assertThat(user.getEmail()).isEqualTo("admin@travel-plan.local");
        assertThat(user.getFullName()).isEqualTo("Administrator");
        assertThat(user.getRole()).isEqualTo(Role.ADMIN);
        assertThat(user.getCreatedAt()).isNotNull().isEqualTo(user.getUpdatedAt());
    }

    @Test
    void changesKeepTheUsernameAndLowerCaseTheEmail() {
        User user = new User("traveler1", "t1@example.com", "Traveler One", "{bcrypt}old", Role.TRAVELER);

        user.changeEmail("New@Example.com");
        user.changeFullName("Traveler Renamed");
        user.changeRole(Role.TRAVEL_MANAGER);
        user.changePasswordHash("{bcrypt}new");

        assertThat(user.getUsername()).isEqualTo("traveler1");
        assertThat(user.getEmail()).isEqualTo("new@example.com");
        assertThat(user.getFullName()).isEqualTo("Traveler Renamed");
        assertThat(user.getRole()).isEqualTo(Role.TRAVEL_MANAGER);
        assertThat(user.getPasswordHash()).isEqualTo("{bcrypt}new");
    }

    @Test
    void touchMovesUpdatedAtOnly() {
        User user = new User("traveler1", "t1@example.com", "Traveler One", "{bcrypt}hash", Role.TRAVELER);
        Instant createdAt = user.getCreatedAt();
        ReflectionTestUtils.setField(user, "updatedAt", Instant.EPOCH);

        user.touch();

        assertThat(user.getUpdatedAt()).isAfter(Instant.EPOCH);
        assertThat(user.getCreatedAt()).isEqualTo(createdAt);
    }
}
