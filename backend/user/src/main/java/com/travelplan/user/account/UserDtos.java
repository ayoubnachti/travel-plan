package com.travelplan.user.account;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;

/** Request and response bodies of the users API (docs/users-api.md). */
public final class UserDtos {

    private UserDtos() {
    }

    /**
     * Password rule shared by create and update: 12 to 72 characters (BCrypt
     * limit).
     */
    static final int PASSWORD_MIN = 12;
    static final int PASSWORD_MAX = 72;

    /** Username rule shared by create and sign-up. */
    static final String USERNAME_PATTERN = "[A-Za-z0-9._-]{3,50}";
    static final String USERNAME_MESSAGE = "3 to 50 letters, digits, '.', '_' or '-'";

    /**
     * Public sign-up (TP-99). No role here on purpose: a {@code role} in the body
     * is ignored, a new account is always a TRAVELER.
     */
    public record SignUpRequest(
            @NotBlank @Pattern(regexp = USERNAME_PATTERN, message = USERNAME_MESSAGE) String username,
            @NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 100) String fullName,
            @NotNull @Size(min = PASSWORD_MIN, max = PASSWORD_MAX) String password) {
    }

    record CreateUserRequest(@NotBlank @Pattern(regexp = USERNAME_PATTERN, message = USERNAME_MESSAGE) String username,
            @NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 100) String fullName,
            @NotNull @Size(min = PASSWORD_MIN, max = PASSWORD_MAX) String password, @NotNull Role role) {
    }

    /**
     * Full replacement of the editable fields. The username can't change; the
     * password is optional (null = keep the current one).
     */
    record UpdateUserRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 100) String fullName,
            @Size(min = PASSWORD_MIN, max = PASSWORD_MAX) String password, @NotNull Role role) {
    }

    /** Never carries the password hash. */
    record UserResponse(UUID id, String username, String email, String fullName, Role role, Instant createdAt,
            Instant updatedAt) {

        static UserResponse of(User user) {
            return new UserResponse(user.getId(), user.getUsername(), user.getEmail(), user.getFullName(),
                    user.getRole(), user.getCreatedAt(), user.getUpdatedAt());
        }
    }

    /** What any role can see of another user: no email, no username. */
    record UserName(UUID id, String fullName, Role role) {

        static UserName of(User user) {
            return new UserName(user.getId(), user.getFullName(), user.getRole());
        }
    }

    /**
     * Own page shape instead of serializing Spring Data's PageImpl (its JSON is not
     * a stable contract).
     */
    record UserPage(List<UserResponse> content, int page, int size, long totalElements, int totalPages) {

        static UserPage of(Page<User> page) {
            return new UserPage(page.getContent().stream().map(UserResponse::of).toList(), page.getNumber(),
                    page.getSize(), page.getTotalElements(), page.getTotalPages());
        }
    }
}
