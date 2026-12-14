package com.travelplan.user.account;

import com.travelplan.user.account.UserDtos.CreateUserRequest;
import com.travelplan.user.account.UserDtos.UpdateUserRequest;
import com.travelplan.user.auth.RefreshTokenRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin CRUD on accounts (TP-16, ADR-015). Duplicates are checked first for a
 * clear message; the unique constraints still catch a race between the two
 * replicas (DataIntegrityViolationException → 409 in ApiExceptionHandler).
 */
@Service
class UserService {

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    UserService(UserRepository users, RefreshTokenRepository refreshTokens, PasswordEncoder passwordEncoder,
            Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    @Transactional
    public User create(CreateUserRequest request) {
        String username = request.username().toLowerCase(Locale.ROOT);
        String email = normalizeEmail(request.email());
        if (users.existsByUsername(username)) {
            throw new UserConflictException("Username '" + username + "' is already taken.");
        }
        if (users.existsByEmail(email)) {
            throw new UserConflictException("Email '" + email + "' is already used by another account.");
        }
        User user = new User(username, email, request.fullName().strip(), hash(request.password()), request.role());
        return users.saveAndFlush(user);
    }

    @Transactional(readOnly = true)
    public Page<User> list(Role role, Pageable pageable) {
        return role == null ? users.findAll(pageable) : users.findByRole(role, pageable);
    }

    @Transactional(readOnly = true)
    public User get(UUID id) {
        return find(id);
    }

    /**
     * Replaces email, full name and role; changes the password only if one is
     * given. A new password ends the user's open sessions (refresh tokens). A new
     * role reaches the user's next access token: refresh reads the role from the
     * database.
     */
    @Transactional
    public User update(UUID id, UpdateUserRequest request) {
        User user = find(id);
        String email = normalizeEmail(request.email());
        if (users.existsByEmailAndIdNot(email, id)) {
            throw new UserConflictException("Email '" + email + "' is already used by another account.");
        }
        if (user.getRole() == Role.ADMIN && request.role() != Role.ADMIN) {
            requireAnotherAdmin(id, "The last ADMIN can't lose the ADMIN role.");
        }
        user.changeEmail(email);
        user.changeFullName(request.fullName().strip());
        user.changeRole(request.role());
        if (request.password() != null) {
            user.changePasswordHash(hash(request.password()));
            refreshTokens.revokeAllForUser(id, clock.instant());
        }
        return users.saveAndFlush(user);
    }

    /**
     * Hard delete (ADR-015). Refresh tokens go with the row (ON DELETE CASCADE); an
     * access token already issued stays valid until it expires (≤ 15 min, known
     * limit). Part 1: a TRAVEL_MANAGER with travels is not checked yet (TP-16 part
     * 2).
     */
    @Transactional
    public void delete(UUID id, UUID currentUserId) {
        if (id.equals(currentUserId)) {
            throw new UserConflictException("You can't delete your own account.");
        }
        User user = find(id);
        if (user.getRole() == Role.ADMIN) {
            requireAnotherAdmin(id, "The last ADMIN can't be deleted.");
        }
        users.delete(user);
        users.flush();
    }

    /**
     * Plain lookup for the methods of this class: calling get() through
     * {@code this} would skip Spring's transaction proxy anyway.
     */
    private User find(UUID id) {
        return users.findById(id).orElseThrow(() -> new UserNotFoundException(id));
    }

    /** Locks the ADMIN rows, then checks one other ADMIN remains. */
    private void requireAnotherAdmin(UUID id, String message) {
        List<User> admins = users.findByRoleForUpdate(Role.ADMIN);
        boolean another = admins.stream().anyMatch(admin -> !admin.getId().equals(id));
        if (!another) {
            throw new UserConflictException(message);
        }
    }

    private String hash(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > UserDtos.PASSWORD_MAX) {
            throw new InvalidPasswordException(
                    "Password is longer than " + UserDtos.PASSWORD_MAX + " bytes in UTF-8 (BCrypt limit).");
        }
        return passwordEncoder.encode(password);
    }

    private static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}