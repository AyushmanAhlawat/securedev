package com.securedev.backend.githubapp;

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
 * Feature O4: a GitHub App installation linked to ONE company (GitHub's installation id is the key, so it can never
 * belong to two). Linked only after the installer proved, with their own GitHub sign-in, that they can see it.
 */
@Entity
@Table(name = "github_installations")
public class GithubInstallation {

    @Id
    @Column(name = "github_installation_id")
    private Long githubInstallationId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    /** The GitHub user or organisation the App is installed on. */
    @Column(name = "account_login", nullable = false, length = 100)
    private String accountLogin;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "installation_status", nullable = false, length = 20)
    private GithubInstallationStatus installationStatus;

    @Column(name = "linked_by_user_account_id")
    private Long linkedByUserAccountId;

    @Column(name = "linked_at", nullable = false)
    private Instant linkedAt;

    /** Required by JPA. */
    protected GithubInstallation() {
    }

    public GithubInstallation(Long githubInstallationId, Long companyId, String accountLogin,
                              Long linkedByUserAccountId, Instant linkedAt) {
        this.githubInstallationId = githubInstallationId;
        this.companyId = companyId;
        this.accountLogin = accountLogin;
        this.installationStatus = GithubInstallationStatus.ACTIVE;
        this.linkedByUserAccountId = linkedByUserAccountId;
        this.linkedAt = linkedAt;
    }

    public void changeStatus(GithubInstallationStatus installationStatus) {
        this.installationStatus = installationStatus;
    }

    /** Linked again by its own company after a removal (same installation id). */
    public void relink(String accountLogin, Long linkedByUserAccountId, Instant linkedAt) {
        this.accountLogin = accountLogin;
        this.installationStatus = GithubInstallationStatus.ACTIVE;
        this.linkedByUserAccountId = linkedByUserAccountId;
        this.linkedAt = linkedAt;
    }

    public Long getGithubInstallationId() { return githubInstallationId; }
    public Long getCompanyId() { return companyId; }
    public String getAccountLogin() { return accountLogin; }
    public GithubInstallationStatus getInstallationStatus() { return installationStatus; }
    public Instant getLinkedAt() { return linkedAt; }
    public Long getLinkedByUserAccountId() { return linkedByUserAccountId; }
}
