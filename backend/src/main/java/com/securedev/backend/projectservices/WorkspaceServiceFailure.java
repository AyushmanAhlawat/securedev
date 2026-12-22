package com.securedev.backend.projectservices;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

/**
 * Feature C2 (I3 follow-up): why a workspace's service is not running, kept across restarts. Fixed, path-free
 * reasons only; never logs or env values.
 */
@Entity
@Table(name = "workspace_service_failures",
        uniqueConstraints = @UniqueConstraint(name = "uk_workspace_service_failure", columnNames = {"workspace_id", "service_alias"}))
public class WorkspaceServiceFailure {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "workspace_service_failure_id")
    private Long workspaceServiceFailureId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "workspace_id", nullable = false, length = 40)
    private String workspaceId;

    @Column(name = "service_alias", nullable = false, length = 40)
    private String serviceAlias;

    @Column(name = "reason", nullable = false, length = 300)
    private String reason;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    protected WorkspaceServiceFailure() {
    }

    public WorkspaceServiceFailure(Long companyId, String workspaceId, String serviceAlias, String reason, Instant recordedAt) {
        this.companyId = companyId;
        this.workspaceId = workspaceId;
        this.serviceAlias = serviceAlias;
        update(reason, recordedAt);
    }

    public void update(String newReason, Instant now) {
        this.reason = newReason.length() > 300 ? newReason.substring(0, 300) : newReason;
        this.recordedAt = now;
    }

    public Long getCompanyId() { return companyId; }
    public String getWorkspaceId() { return workspaceId; }
    public String getServiceAlias() { return serviceAlias; }
    public String getReason() { return reason; }
    public Instant getRecordedAt() { return recordedAt; }
}
