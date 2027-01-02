package com.travelplan.user.account;

import com.travelplan.user.auth.RefreshCookies;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A user deletes their own account (TP-110, docs/contracts.md "Privacy"). Open
 * to the three roles (SecurityConfig). The id is the token's subject: there is
 * no id in the path or the body. {@code /me} is a literal path, so it wins over
 * {@code DELETE /api/users/{id}}.
 */
@RestController
class OwnAccountController {

    private final UserService userService;
    private final RefreshCookies cookies;

    OwnAccountController(UserService userService, RefreshCookies cookies) {
        this.userService = userService;
        this.cookies = cookies;
    }

    /**
     * 204 and the refresh cookie is cleared. The refresh tokens are already gone
     * with the row (ON DELETE CASCADE); the access token stays valid until it
     * expires (at most 15 minutes, docs/auth.md).
     */
    @DeleteMapping("/api/users/me")
    ResponseEntity<Void> deleteMe(@AuthenticationPrincipal Jwt jwt) {
        userService.deleteOwnAccount(UUID.fromString(jwt.getSubject()));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear().toString()).build();
    }
}
