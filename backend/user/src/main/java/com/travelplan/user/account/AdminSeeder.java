package com.travelplan.user.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

/**
 * Creates the first ADMIN account on start if none exists (ADR-013, README "Log
 * in"). Both user replicas start together: if both try, the unique username
 * stops the second one, which carries on. A later password change in Vault does
 * not change an existing account. Email and full name are fixed here and can be
 * changed later through the users API.
 */
@Component
@EnableConfigurationProperties(AdminProperties.class)
class AdminSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminSeeder.class);

    static final String ADMIN_EMAIL = "admin@travel-plan.local";
    static final String ADMIN_FULL_NAME = "Administrator";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AdminProperties admin;

    AdminSeeder(UserRepository users, PasswordEncoder passwordEncoder, AdminProperties admin) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.admin = admin;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.existsByRole(Role.ADMIN)) {
            return;
        }
        Assert.hasText(admin.username(), "travelplan.admin.username is empty: is secret/user/admin in Vault?");
        Assert.hasText(admin.password(), "travelplan.admin.password is empty: is secret/user/admin in Vault?");
        try {
            users.saveAndFlush(new User(admin.username(), ADMIN_EMAIL, ADMIN_FULL_NAME,
                    passwordEncoder.encode(admin.password()), Role.ADMIN));
            log.info("Seeded ADMIN account '{}'", admin.username());
        } catch (DataIntegrityViolationException _) {
            log.info("ADMIN account '{}' was created by the other replica", admin.username());
        }
    }
}
