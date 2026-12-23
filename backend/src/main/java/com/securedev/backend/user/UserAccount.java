package com.securedev.backend.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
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

    /** Feature O2: Argon2id; null for accounts from before O2 until their invite link sets one (O3). */
    @Column(name = "password_hash")
    private String passwordHash;

    /** Feature O2: the TOTP secret, AES-GCM encrypted (SecretBox); set at enrolment, valid once confirmed. */
    @Column(name = "totp_secret_encrypted")
    private String totpSecretEncrypted;

    @Column(name = "totp_confirmed_at")
    private Instant totpConfirmedAt;

    /** The last accepted TOTP time step: a code is never accepted twice. */
    @Column(name = "totp_last_used_step")
    private Long totpLastUsedStep;

    @Column(name = "failed_login_count", nullable = false)
    private int failedLoginCount;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "company_role", nullable = false, length = 20)
    private CompanyRole companyRole = CompanyRole.DEVELOPER;

    /** Feature O3: the custom role when companyRole is CUSTOM, else null. */
    @Column(name = "custom_role_id")
    private Long customRoleId;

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

    /** Feature O2: the person who signs a company up: its first OWNER, with a password, authenticator still to come. */
    public static UserAccount companyOwner(Long companyId, String name, String email, String passwordHash) {
        UserAccount owner = new UserAccount(companyId, null, null, name);
        owner.email = email;
        owner.passwordHash = passwordHash;
        owner.companyRole = CompanyRole.OWNER;
        return owner;
    }

    /** Feature O3: someone who accepted an invite (new account; the authenticator is set up next). */
    public static UserAccount fromInvite(Long companyId, String name, String email, String passwordHash,
                                         CompanyRole companyRole, Long customRoleId) {
        UserAccount member = new UserAccount(companyId, null, null, name);
        member.email = email;
        member.passwordHash = passwordHash;
        member.assignRole(companyRole, customRoleId);
        return member;
    }

    /** Feature O3: an existing INVITED account (from GitHub sign-in) accepts its invite: keeps its projects. */
    public void acceptInvite(String name, String email, String passwordHash, CompanyRole companyRole,
                             Long customRoleId) {
        this.displayName = name;
        this.email = email;
        this.passwordHash = passwordHash;
        this.userStatus = UserAccountStatus.ACTIVE;
        assignRole(companyRole, customRoleId);
    }

    public void assignRole(CompanyRole companyRole, Long customRoleId) {
        if ((companyRole == CompanyRole.CUSTOM) != (customRoleId != null)) {
            throw new IllegalArgumentException("A custom role needs its id; a built-in role has none");
        }
        this.companyRole = companyRole;
        this.customRoleId = customRoleId;
    }

    /** Feature O3: out of the company; a built-in role so a custom role can still be deleted later. */
    public void markRemoved() {
        this.userStatus = UserAccountStatus.REMOVED;
        this.companyRole = CompanyRole.VIEWER;
        this.customRoleId = null;
    }

    /** Feature O3: a removed member invited again sets up a new authenticator. */
    public void clearAuthenticator() {
        this.totpSecretEncrypted = null;
        this.totpConfirmedAt = null;
        this.totpLastUsedStep = null;
    }

    public boolean isActive() {
        return userStatus == UserAccountStatus.ACTIVE;
    }

    public void recordSignIn(Instant now) {
        this.lastLoginAt = now;
        this.failedLoginCount = 0;
        this.lockedUntil = null;
    }

    /** @return true if this failure locked the account */
    public boolean recordFailedSignIn(int lockoutThreshold, Instant lockedUntilIfLocked) {
        this.failedLoginCount++;
        if (failedLoginCount >= lockoutThreshold) {
            this.failedLoginCount = 0;
            this.lockedUntil = lockedUntilIfLocked;
            return true;
        }
        return false;
    }

    public boolean isLockedAt(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    public void startTotpEnrolment(String encryptedSecret) {
        this.totpSecretEncrypted = encryptedSecret;
        this.totpConfirmedAt = null;
        this.totpLastUsedStep = null;
    }

    public void confirmTotp(Instant now, long usedStep) {
        this.totpConfirmedAt = now;
        this.totpLastUsedStep = usedStep;
    }

    public void recordTotpUse(long usedStep) {
        this.totpLastUsedStep = usedStep;
    }

    public void changePassword(String newPasswordHash) {
        this.passwordHash = newPasswordHash;
        this.failedLoginCount = 0;
        this.lockedUntil = null;
    }

    public boolean hasConfirmedTotp() {
        return totpConfirmedAt != null && totpSecretEncrypted != null;
    }

    /** Settings: the member's own display name. */
    public void rename(String newDisplayName) {
        this.displayName = newDisplayName;
    }

    /** Settings: the member's GitHub identity (id + login only; no token is kept). */
    public void linkGithubIdentity(Long newGithubUserId, String newGithubLogin) {
        this.githubUserId = newGithubUserId;
        this.githubLogin = newGithubLogin;
    }

    /** Settings: the member's GitHub identity is removed. */
    public void unlinkGithubIdentity() {
        this.githubUserId = null;
        this.githubLogin = null;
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
    public String getPasswordHash() { return passwordHash; }
    public String getTotpSecretEncrypted() { return totpSecretEncrypted; }
    public Long getTotpLastUsedStep() { return totpLastUsedStep; }
    public CompanyRole getCompanyRole() { return companyRole; }
    public Long getCustomRoleId() { return customRoleId; }
}