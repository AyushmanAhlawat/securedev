package com.securedev.backend.git;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

/**
 * A branch a user created through SecureDev. Only its owner may commit, push or open a PR on it.
 * Ids are plain columns (no JPA relations) so the git package stays independent of other modules.
 */
@Entity
@Table(
        name = "workspace_branches",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_workspace_branch_project_name",
                columnNames = {"shared_project_id", "branch_name"})
)
public class WorkspaceBranch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long workspaceBranchId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    /** The workspace the branch was created in. */
    @Column(name = "workspace_id", nullable = false, length = 40)
    private String workspaceId;

    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    /** Full name, e.g. "securedev/octocat/fix-login". */
    @Column(name = "branch_name", nullable = false, length = 255)
    private String branchName;

    @Column(name = "owner_user_account_id", nullable = false)
    private Long ownerUserAccountId;

    @Column(name = "base_branch_name", nullable = false, length = 255)
    private String baseBranchName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected WorkspaceBranch() {
    }

    public WorkspaceBranch(Long companyId, String workspaceId, Long sharedProjectId, String branchName,
                           Long ownerUserAccountId, String baseBranchName) {
        this.companyId = companyId;
        this.workspaceId = workspaceId;
        this.sharedProjectId = sharedProjectId;
        this.branchName = branchName;
        this.ownerUserAccountId = ownerUserAccountId;
        this.baseBranchName = baseBranchName;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public Long getCompanyId() { return companyId; }
    public Long getWorkspaceBranchId() { return workspaceBranchId; }
    public String getWorkspaceId() { return workspaceId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public String getBranchName() { return branchName; }
    public Long getOwnerUserAccountId() { return ownerUserAccountId; }
    public String getBaseBranchName() { return baseBranchName; }
    public Instant getCreatedAt() { return createdAt; }
}
