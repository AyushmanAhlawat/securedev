package com.securedev.backend.toolchain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/** One tool of one project: either PROPOSED (from the repo) or CONFIRMED (by the owner). */
@Entity
@Table(
        name = "project_toolchains",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_project_toolchain_project_tool_state",
                columnNames = {"shared_project_id", "tool_name", "state"})
)
public class ProjectToolchain {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_toolchain_id")
    private Long projectToolchainId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    @Column(name = "tool_name", nullable = false, length = 16)
    private String toolName;

    /** As asked: "22", "22.11", "stable". */
    @Column(name = "requested_version", nullable = false, length = 32)
    private String requestedVersion;

    /** Resolved, e.g. "22.24.0". Null while PROPOSED. */
    @Column(name = "exact_version", length = 32)
    private String exactVersion;

    // VARCHAR, not a MySQL enum: ddl-auto=update could not add new values to an enum column later.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "state", nullable = false, length = 20)
    private ProjectToolchainState state;

    @Column(name = "confirmed_by_user_account_id")
    private Long confirmedByUserAccountId;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    /** Required by JPA. */
    protected ProjectToolchain() {
    }

    public static ProjectToolchain proposed(Long companyId, Long sharedProjectId, String toolName, String requestedVersion) {
        ProjectToolchain projectToolchain = new ProjectToolchain();
        projectToolchain.companyId = companyId;
        projectToolchain.sharedProjectId = sharedProjectId;
        projectToolchain.toolName = toolName;
        projectToolchain.requestedVersion = requestedVersion;
        projectToolchain.state = ProjectToolchainState.PROPOSED;
        return projectToolchain;
    }

    public static ProjectToolchain confirmed(Long companyId, Long sharedProjectId, String toolName, String requestedVersion,
                                             String exactVersion, Long confirmedByUserAccountId) {
        ProjectToolchain projectToolchain = new ProjectToolchain();
        projectToolchain.companyId = companyId;
        projectToolchain.sharedProjectId = sharedProjectId;
        projectToolchain.toolName = toolName;
        projectToolchain.requestedVersion = requestedVersion;
        projectToolchain.exactVersion = exactVersion;
        projectToolchain.state = ProjectToolchainState.CONFIRMED;
        projectToolchain.confirmedByUserAccountId = confirmedByUserAccountId;
        projectToolchain.confirmedAt = Instant.now();
        return projectToolchain;
    }

    @PrePersist
    void onCreate() {
        this.recordedAt = Instant.now();
    }

    public Long getCompanyId() { return companyId; }
    public Long getProjectToolchainId() { return projectToolchainId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public String getToolName() { return toolName; }
    public String getRequestedVersion() { return requestedVersion; }
    public String getExactVersion() { return exactVersion; }
    public ProjectToolchainState getState() { return state; }
    public Long getConfirmedByUserAccountId() { return confirmedByUserAccountId; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public Instant getRecordedAt() { return recordedAt; }
}
