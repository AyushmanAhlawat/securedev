package com.securedev.backend.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Feature O2: one signed-in browser. The HTTP session only holds this id; every request checks the row (revoked,
 * past the 7-day limit), so "sign out everywhere" and a password reset end sessions on any server node.
 */
@Entity
@Table(name = "user_sessions")
public class UserSession {

    @Id
    @Column(name = "user_session_id", length = 36)
    private String userSessionId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "user_account_id", nullable = false, updatable = false)
    private Long userAccountId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "sign_in_method", nullable = false, length = 20)
    private SignInMethod signInMethod;

    /** Browser description for "your sessions" (cut to 120 characters). */
    @Column(name = "user_agent", length = 120)
    private String userAgent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    /** Required by JPA. */
    protected UserSession() {
    }

    UserSession(String userSessionId, Long companyId, Long userAccountId, SignInMethod signInMethod, String userAgent,
                Instant now, Instant expiresAt) {
        this.userSessionId = userSessionId;
        this.companyId = companyId;
        this.userAccountId = userAccountId;
        this.signInMethod = signInMethod;
        this.userAgent = userAgent;
        this.createdAt = now;
        this.lastSeenAt = now;
        this.expiresAt = expiresAt;
    }

    boolean isUsableAt(Instant now) {
        return revokedAt == null && now.isBefore(expiresAt);
    }

    void revoke(Instant now) {
        if (revokedAt == null) {
            this.revokedAt = now;
        }
    }

    void seenAt(Instant now) {
        this.lastSeenAt = now;
    }

    public String getUserSessionId() { return userSessionId; }
    public Long getCompanyId() { return companyId; }
    public Long getUserAccountId() { return userAccountId; }
    public SignInMethod getSignInMethod() { return signInMethod; }
    public String getUserAgent() { return userAgent; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
