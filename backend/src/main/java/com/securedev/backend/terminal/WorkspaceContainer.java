package com.securedev.backend.terminal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/** The Docker container of one workspace (at most one). The container id is internal: never sent to the browser. */
@Entity
@Table(name = "workspace_containers")
public class WorkspaceContainer {

    @Id
    @Column(name = "workspace_id", length = 40)
    private String workspaceId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    /** Lets a disabled project's containers be found without the workspace module. */
    @Column(name = "shared_project_id")
    private Long sharedProjectId;

    @Column(name = "container_id", length = 80)
    private String containerId;

    /** SHA-256 of the image + environment + mounts the container was created with; a change means "recreate". */
    @Column(name = "spec_fingerprint", length = 64)
    private String specFingerprint;

    // VARCHAR, not a MySQL enum: ddl-auto=update could not add new values to an enum column later.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "state", nullable = false, length = 20)
    private WorkspaceContainerState state;

    /** Last terminal open/close or traffic; the idle reaper stops containers that have been idle too long. */
    @Column(name = "last_activity_at", nullable = false)
    private Instant lastActivityAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected WorkspaceContainer() {
    }

    public WorkspaceContainer(Long companyId, String workspaceId, Long sharedProjectId) {
        this.companyId = companyId;
        this.workspaceId = workspaceId;
        this.sharedProjectId = sharedProjectId;
        this.state = WorkspaceContainerState.STOPPED;
        this.lastActivityAt = Instant.now();
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public void markRunning(String runningContainerId, String runningSpecFingerprint, Instant activityAt) {
        this.containerId = runningContainerId;
        this.specFingerprint = runningSpecFingerprint;
        this.state = WorkspaceContainerState.RUNNING;
        this.lastActivityAt = activityAt;
    }

    public void markStopped() {
        this.state = WorkspaceContainerState.STOPPED;
    }

    /** Someone removed the container behind SecureDev's back: forget it (the next terminal creates a new one). */
    public void markRemovedOutsideSecureDev() {
        this.containerId = null;
        this.specFingerprint = null;
        this.state = WorkspaceContainerState.STOPPED;
    }

    /** The container is removed after a failure, so its id is forgotten too. */
    public void markFailed() {
        this.containerId = null;
        this.specFingerprint = null;
        this.state = WorkspaceContainerState.FAILED;
    }

    public void recordActivity(Instant activityAt) {
        this.lastActivityAt = activityAt;
    }

    public Long getCompanyId() { return companyId; }
    public String getWorkspaceId() { return workspaceId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public String getContainerId() { return containerId; }
    public String getSpecFingerprint() { return specFingerprint; }
    public WorkspaceContainerState getState() { return state; }
    public Instant getLastActivityAt() { return lastActivityAt; }
    public Instant getCreatedAt() { return createdAt; }
}
