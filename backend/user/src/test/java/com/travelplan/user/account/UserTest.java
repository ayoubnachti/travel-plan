package com.travelplan.user.account;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UserTest {

    @Test
    void newUserGetsAnIdTimestampsAndALowerCaseUsername() {
        User user = new User("Admin", "{bcrypt}hash", Role.ADMIN);

        assertThat(user.getId()).isNotNull();
        assertThat(user.getUsername()).isEqualTo("admin");
        assertThat(user.getRole()).isEqualTo(Role.ADMIN);
        assertThat(user.getCreatedAt()).isNotNull().isEqualTo(user.getUpdatedAt());
    }

    @Test
    void touchMovesUpdatedAtOnly() throws InterruptedException {
        User user = new User("traveler1", "{bcrypt}hash", Role.TRAVELER);
        Thread.sleep(2);

        user.touch();

        assertThat(user.getUpdatedAt()).isAfter(user.getCreatedAt());
    }
}
