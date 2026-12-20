package com.travelplan.user.auth;

import com.travelplan.user.account.UserDtos.SignUpRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sign-up, login, refresh, logout (ADR-013). Open routes: they are how a client
 * gets a token. The access token goes in the body (kept in memory by the SPA),
 * the refresh token only in the HttpOnly cookie.
 */
@RestController
@RequestMapping(RefreshCookies.PATH)
class AuthController {

    private final AuthService authService;
    private final RefreshCookies cookies;

    AuthController(AuthService authService, RefreshCookies cookies) {
        this.authService = authService;
        this.cookies = cookies;
    }

    record LoginRequest(@NotBlank @Size(max = 50) String username, @NotBlank @Size(max = 72) String password) {
    }

    record TokenResponse(String accessToken, String tokenType, long expiresIn) {
    }

    /** Public sign-up (TP-99): always a TRAVELER, logged in at once. */
    @PostMapping("/register")
    ResponseEntity<TokenResponse> register(@Valid @RequestBody SignUpRequest request) {
        return respond(HttpStatus.CREATED, authService.register(request));
    }

    @PostMapping("/login")
    ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request) {
        return respond(HttpStatus.OK, authService.login(request.username(), request.password()));
    }

    @PostMapping("/refresh")
    ResponseEntity<TokenResponse> refresh(
            @CookieValue(name = RefreshCookies.NAME, required = false) String refreshToken) {
        return respond(HttpStatus.OK, authService.refresh(refreshToken));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = RefreshCookies.NAME, required = false) String refreshToken) {
        authService.logout(refreshToken);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear().toString()).build();
    }

    /** 401 and the cookie is cleared, so the browser stops sending a dead token. */
    @ExceptionHandler(InvalidRefreshTokenException.class)
    ResponseEntity<ProblemDetail> invalidRefreshToken(InvalidRefreshTokenException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.SET_COOKIE, cookies.clear().toString())
                .body(problem);
    }

    private ResponseEntity<TokenResponse> respond(HttpStatus status, Session session) {
        // Measured from the session's own "now": no second clock read, so no 899 /
        // 604799.
        long expiresIn = Duration.between(session.issuedAt(), session.accessToken().expiresAt()).toSeconds();
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE,
                        cookies.create(session.refreshToken(), session.refreshTokenExpiresAt(), session.issuedAt())
                                .toString())
                .body(new TokenResponse(session.accessToken().value(), "Bearer", expiresIn));
    }
}
