package com.travelplan.user.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * An account. Table {@code users}, created by Flyway V1, email and full name
 * added by V2. The username never changes after creation; everything else can.
 */
@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // for JPA
public class User {

    @Id
    private UUID id;

    @Column(nullable = false, length = 50, unique = true)
    private String username;

    @Column(nullable = false, length = 254, unique = true)
    private String email;

    @Column(name = "full_name", nullable = false, length = 100)
    private String fullName;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Getter(AccessLevel.NONE)
    private long version;

    /**
     * New account. Username and email are stored in lower case (the table enforces
     * both).
     */
    public User(String username, String email, String fullName, String passwordHash, Role role) {
        this.id = UUID.randomUUID();
        this.username = username.toLowerCase(Locale.ROOT);
        this.email = email.toLowerCase(Locale.ROOT);
        this.fullName = fullName;
        this.passwordHash = passwordHash;
        this.role = role;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public void changeEmail(String email) {
        this.email = email.toLowerCase(Locale.ROOT);
    }

    public void changeFullName(String fullName) {
        this.fullName = fullName;
    }

    public void changeRole(Role role) {
        this.role = role;
    }

    /** Takes a hash, never a raw password: hashing is the caller's job. */
    public void changePasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }
}
