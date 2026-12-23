package com.securedev.backend.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Feature O2: a sign-up before its company exists (so it has no company yet). One email code at a time (keyed hash,
 * 10 minutes, 5 attempts); completing it creates the company and its owner.
 */
@Entity
@Table(name = "account_signups")
public class AccountSignup {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "signup_id")
    private Long signupId;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "email", nullable = false, length = 254)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "signup_status", nullable = false, length = 30)
    private SignupStatus signupStatus;

    @Column(name = "code_hash", length = 64)
    private String codeHash;

    @Column(name = "code_expires_at")
    private Instant codeExpiresAt;

    @Column(name = "code_attempts", nullable = false)
    private int codeAttempts;

    @Column(name = "code_sent_at")
    private Instant codeSentAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    /** Required by JPA. */
    protected AccountSignup() {
    }

    public AccountSignup(String name, String email, String passwordHash, Instant now) {
        this.name = name;
        this.email = email;
        this.passwordHash = passwordHash;
        this.signupStatus = SignupStatus.PENDING_VERIFICATION;
        this.createdAt = now;
    }

    void newCode(String codeHash, Instant now, Instant expiresAt) {
        this.codeHash = codeHash;
        this.codeSentAt = now;
        this.codeExpiresAt = expiresAt;
        this.codeAttempts = 0;
    }

    /** @return false when no code may be tried any more (expired or attempts used up) */
    boolean canTryCode(Instant now, int maxAttempts) {
        return codeHash != null && codeExpiresAt != null && now.isBefore(codeExpiresAt) && codeAttempts < maxAttempts;
    }

    void recordWrongCode() {
        this.codeAttempts++;
    }

    void markVerified(Instant now) {
        this.signupStatus = SignupStatus.VERIFIED;
        this.verifiedAt = now;
        this.codeHash = null;
        this.codeExpiresAt = null;
    }

    void markCompleted(Instant now) {
        this.signupStatus = SignupStatus.COMPLETED;
        this.completedAt = now;
    }

    public Long getSignupId() { return signupId; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public SignupStatus getSignupStatus() { return signupStatus; }
    public String getCodeHash() { return codeHash; }
    public Instant getCodeSentAt() { return codeSentAt; }
}
