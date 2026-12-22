package com.securedev.backend.packages;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * One package (name + version) a workspace downloaded through the gateway, with how often and when. Owner
 * view only; kept 30 days after it was last seen. Names and versions only: never URLs, headers or content.
 */
@Entity
@Table(
        name = "workspace_package_requests",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_workspace_package_request",
                columnNames = {"workspace_id", "ecosystem", "package_name", "package_version"}),
        indexes = {
                @Index(name = "idx_workspace_package_request_company_project", columnList = "company_id, shared_project_id, last_seen_at"),
                @Index(name = "idx_workspace_package_request_last_seen", columnList = "last_seen_at")
        }
)
public class WorkspacePackageRequest {

    public static final int MAX_PACKAGE_NAME_LENGTH = 214;
    public static final int MAX_PACKAGE_VERSION_LENGTH = 64;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "workspace_package_request_id")
    private Long workspacePackageRequestId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "workspace_id", nullable = false, length = 40)
    private String workspaceId;

    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    @Column(name = "user_account_id", nullable = false)
    private Long userAccountId;

    // VARCHAR, not a MySQL enum: ddl-auto=update could not add new values to an enum column later.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "ecosystem", nullable = false, length = 20)
    private PackageEcosystem ecosystem;

    @Column(name = "package_name", nullable = false, length = MAX_PACKAGE_NAME_LENGTH)
    private String packageName;

    @Column(name = "package_version", nullable = false, length = MAX_PACKAGE_VERSION_LENGTH)
    private String packageVersion;

    @Column(name = "request_count", nullable = false)
    private long requestCount;

    @Column(name = "first_seen_at", nullable = false)
    private Instant firstSeenAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    /** Required by JPA. */
    protected WorkspacePackageRequest() {
    }

    public WorkspacePackageRequest(Long companyId, String workspaceId, Long sharedProjectId, Long userAccountId,
                                   PackageEcosystem ecosystem, String packageName, String packageVersion) {
        this.companyId = companyId;
        this.workspaceId = workspaceId;
        this.sharedProjectId = sharedProjectId;
        this.userAccountId = userAccountId;
        this.ecosystem = ecosystem;
        this.packageName = packageName;
        this.packageVersion = packageVersion;
    }

    /** Adds requests seen between firstSeen and lastSeen (the window only ever widens). */
    public void recordRequests(long count, Instant firstSeen, Instant lastSeen) {
        this.requestCount += count;
        if (this.firstSeenAt == null || firstSeen.isBefore(this.firstSeenAt)) {
            this.firstSeenAt = firstSeen;
        }
        if (this.lastSeenAt == null || lastSeen.isAfter(this.lastSeenAt)) {
            this.lastSeenAt = lastSeen;
        }
    }

    public Long getCompanyId() { return companyId; }
    public Long getWorkspacePackageRequestId() { return workspacePackageRequestId; }
    public String getWorkspaceId() { return workspaceId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public Long getUserAccountId() { return userAccountId; }
    public PackageEcosystem getEcosystem() { return ecosystem; }
    public String getPackageName() { return packageName; }
    public String getPackageVersion() { return packageVersion; }
    public long getRequestCount() { return requestCount; }
    public Instant getFirstSeenAt() { return firstSeenAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }
}
