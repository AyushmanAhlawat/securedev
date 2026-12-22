package com.securedev.backend.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * A person in one company (Feature O: accounts belong to one company; the same email in two companies is two accounts).
 * Identity only: no GitHub token and no repo permission is stored here.
 */
@Entity
@Table(name = "user_accounts")
public class UserAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long userAccountId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    /** Unique per company; set at sign-up or by an invite (O2/O3). Null for accounts from before Feature O. */
    @Column(name = "email", length = 254)
    private String email;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "user_status", nullable = false, length = 20)
    private UserAccountStatus userStatus;

    /** GitHub's numeric user id (unique per company): never changes, even if the login is renamed. */
    @Column
    private Long githubUserId;

    /** GitHub username, e.g. "octocat" (can change, so it is updated on each login). */
    @Column(length = 100)
    private String githubLogin;

    @Column(length = 200)
    private String displayName;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant lastLoginAt;

    /** Required by JPA. */
    protected UserAccount() {
    }

    public UserAccount(Long companyId, Long githubUserId, String githubLogin, String displayName) {
        this.companyId = companyId;
        this.userStatus = UserAccountStatus.ACTIVE;
        this.githubUserId = githubUserId;
        this.githubLogin = githubLogin;
        this.displayName = displayName;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.lastLoginAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.lastLoginAt = Instant.now();
    }

    /** Called on each login to keep the GitHub profile in sync. */
    public void updateGithubProfile(String githubLogin, String displayName) {
        this.githubLogin = githubLogin;
        this.displayName = displayName;
        this.lastLoginAt = Instant.now();
    }

    public Long getUserAccountId() { return userAccountId; }
    public Long getCompanyId() { return companyId; }
    public String getEmail() { return email; }
    public UserAccountStatus getUserStatus() { return userStatus; }
    public Long getGithubUserId() { return githubUserId; }
    public String getGithubLogin() { return githubLogin; }
    public String getDisplayName() { return displayName; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastLoginAt() { return lastLoginAt; }
}