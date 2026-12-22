package com.securedev.backend.workspace;

import com.securedev.backend.project.SharedProject;
import com.securedev.backend.user.UserAccount;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

/**
 * One user's working copy of one shared project, stored on the SecureDev server.
 * workspaceDirectoryPath is INTERNAL — never send it to the browser.
 */
@Entity
@Table(
        name = "workspaces",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_workspace_project_user",
                columnNames = {"shared_project_id", "workspace_user_account_id"})
)
public class Workspace {

    /** e.g. "ws-1a2b3c4d" (same format as before, so routes don't change). */
    @Id
    @Column(length = 40)
    private String workspaceId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shared_project_id", nullable = false)
    private SharedProject sharedProject;

    /** The user who works in this workspace. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_user_account_id", nullable = false)
    private UserAccount workspaceUserAccount;

    /** Absolute folder on the server. Internal only. */
    @Column(nullable = false, length = 1000)
    private String workspaceDirectoryPath;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private WorkspaceStatus status;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected Workspace() {
    }

    public Workspace(String workspaceId, SharedProject sharedProject,
                     UserAccount workspaceUserAccount, String workspaceDirectoryPath) {
        this.companyId = sharedProject.getCompanyId();
        this.workspaceId = workspaceId;
        this.sharedProject = sharedProject;
        this.workspaceUserAccount = workspaceUserAccount;
        this.workspaceDirectoryPath = workspaceDirectoryPath;
        this.status = WorkspaceStatus.CREATING;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public Long getCompanyId() { return companyId; }
    public String getWorkspaceId() { return workspaceId; }
    public SharedProject getSharedProject() { return sharedProject; }
    public UserAccount getWorkspaceUserAccount() { return workspaceUserAccount; }
    public String getWorkspaceDirectoryPath() { return workspaceDirectoryPath; }
    public WorkspaceStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }

    /** Feature O1: the work tree moved into the company's folder. */
    public void moveWorkTreeTo(String workspaceDirectoryPath) {
        this.workspaceDirectoryPath = workspaceDirectoryPath;
    }

    public void setStatus(WorkspaceStatus status) {
        this.status = status;
    }
}