package com.travelplan.user.account;

import com.travelplan.user.account.UserDtos.CreateUserRequest;
import com.travelplan.user.account.UserDtos.UpdateUserRequest;
import com.travelplan.user.account.UserDtos.UserPage;
import com.travelplan.user.account.UserDtos.UserResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Users CRUD for the admin dashboard (TP-16). ADMIN only, like every API in
 * phase 1 (SecurityConfig). Errors: ApiExceptionHandler (ADR-020).
 * {@code /api/users/me} and {@code /api/users/ping} are literal paths, so they
 * win over {@code /{id}}.
 */
@RestController
@RequestMapping("/api/users")
class UserController {

    private final UserService userService;

    UserController(UserService userService) {
        this.userService = userService;
    }

    @PostMapping
    ResponseEntity<UserResponse> create(@Valid @RequestBody CreateUserRequest request) {
        User user = userService.create(request);
        // Relative Location: the service doesn't know the public host behind Caddy and
        // the gateway.
        return ResponseEntity.created(URI.create("/api/users/" + user.getId())).body(UserResponse.of(user));
    }

    /** Sorted by username so pages are stable. {@code role} is optional. */
    @GetMapping
    UserPage list(@RequestParam(required = false) Role role, @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return UserPage.of(userService.list(role, PageRequest.of(page, size, Sort.by("username"))));
    }

    @GetMapping("/{id}")
    UserResponse get(@PathVariable UUID id) {
        return UserResponse.of(userService.get(id));
    }

    @PutMapping("/{id}")
    UserResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateUserRequest request) {
        return UserResponse.of(userService.update(id, request));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        userService.delete(id, UUID.fromString(jwt.getSubject()));
        return ResponseEntity.noContent().build();
    }
}
