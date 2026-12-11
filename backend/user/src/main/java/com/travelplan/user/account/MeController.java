package com.travelplan.user.account;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Who is logged in, read from the access token. ADMIN only, like every API in
 * phase 1.
 */
@RestController
public class MeController {

    record Me(String id, String username, String role) {
    }

    @GetMapping("/api/users/me")
    Me me(@AuthenticationPrincipal Jwt jwt) {
        return new Me(jwt.getSubject(), jwt.getClaimAsString("preferred_username"), jwt.getClaimAsString("role"));
    }
}
