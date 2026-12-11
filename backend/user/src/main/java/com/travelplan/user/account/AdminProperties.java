package com.travelplan.user.account;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Login of the seeded ADMIN, read from Vault {@code secret/user/admin}
 * (ADR-013).
 */
@ConfigurationProperties("travelplan.admin")
public record AdminProperties(String username, String password) {
}
