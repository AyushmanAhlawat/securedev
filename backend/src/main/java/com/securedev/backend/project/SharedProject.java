package com.securedev.backend.project;

import com.securedev.backend.user.UserAccount;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * A GitHub repository that an owner connected to SecureDev for sharing.
 * Stores only the repo's coordinates — never a GitHub token.
 */
@Entity
@Table(
        name = "shared_projects",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_shared_project_company_repo",
                columnNames = {"company_id", "github_repo_owner", "github_repo_name"})
)
public class SharedProject {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long sharedProjectId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    /** GitHub org or user that owns the repo, e.g. "acme". */
    @Column(name = "github_repo_owner", nullable = false, length = 100)
    private String githubRepoOwner;

    /** Repo name, e.g. "payments-service". */
    @Column(name = "github_repo_name", nullable = false, length = 100)
    private String githubRepoName;

    /** Branch members start from, e.g. "main". */
    @Column(nullable = false, length = 255)
    private String defaultBranchName;

    /** The SecureDev user who connected the repo. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_user_account_id", nullable = false)
    private UserAccount ownerUserAccount;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    /** GitHub App installation that covers this repo. Null for projects connected before Feature D. */
    @Column(name = "github_app_installation_id")
    private Long githubAppInstallationId;

    /**
     * ACTIVE unless GitHub told us (webhook) that the App lost access. The column default makes
     * rows that existed before this column was added ACTIVE under ddl-auto=update.
     * VARCHAR, not a MySQL enum: ddl-auto=update could not add new values to an enum column later.
     */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @ColumnDefault("'ACTIVE'")
    @Column(name = "shared_project_status", nullable = false, length = 30)
    private SharedProjectStatus sharedProjectStatus = SharedProjectStatus.ACTIVE;

    /** Feature I4: app preview for this project's workspaces; only the owner changes it. Off by default. */
    @ColumnDefault("false")
    @Column(name = "preview_enabled", nullable = false)
    private boolean previewEnabled = false;

    /** Required by JPA. */
    protected SharedProject() {
    }

    public SharedProject(String githubRepoOwner, String githubRepoName,
                         String defaultBranchName, UserAccount ownerUserAccount) {
        this.companyId = ownerUserAccount.getCompanyId();
        this.githubRepoOwner = githubRepoOwner;
        this.githubRepoName = githubRepoName;
        this.defaultBranchName = defaultBranchName;
        this.ownerUserAccount = ownerUserAccount;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    /** "owner/repo", e.g. "acme/payments-service". */
    public Long getCompanyId() { return companyId; }
    public String getGithubRepoFullName() {
        return githubRepoOwner + "/" + githubRepoName;
    }

    public Long getSharedProjectId() { return sharedProjectId; }
    public String getGithubRepoOwner() { return githubRepoOwner; }
    public String getGithubRepoName() { return githubRepoName; }
    public String getDefaultBranchName() { return defaultBranchName; }

    /** The name must already be validated (GitHub's default branch). */
    public void setDefaultBranchName(String defaultBranchName) {
        this.defaultBranchName = defaultBranchName;
    }
    public UserAccount getOwnerUserAccount() { return ownerUserAccount; }
    public Instant getCreatedAt() { return createdAt; }
    public Long getGithubAppInstallationId() { return githubAppInstallationId; }
    public void setGithubAppInstallationId(Long githubAppInstallationId) { this.githubAppInstallationId = githubAppInstallationId; }
    public SharedProjectStatus getSharedProjectStatus() { return sharedProjectStatus; }
    public void setSharedProjectStatus(SharedProjectStatus sharedProjectStatus) { this.sharedProjectStatus = sharedProjectStatus; }
    public boolean isPreviewEnabled() { return previewEnabled; }
    public void setPreviewEnabled(boolean previewEnabled) { this.previewEnabled = previewEnabled; }

    public boolean isActive() {
        return sharedProjectStatus == SharedProjectStatus.ACTIVE;
    }
}