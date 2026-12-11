package com.travelplan.user.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Refresh token and cookie settings (ADR-013). */
@ConfigurationProperties("travelplan.auth")
public record AuthProperties(Duration refreshTokenTtl, boolean cookieSecure) {
}
