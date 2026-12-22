package com.securedev.backend.projectservices;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Duration;
import java.time.Instant;

/**
 * The latest setup run of one workspace (one row per workspace, replaced when a newer confirmed version runs).
 * The log is size-capped and readable ONLY by the workspace's user and the project owner; never logged or audited.
 */
@Entity
@Table(
        name = "workspace_setup_runs",
        uniqueConstraints = @UniqueConstraint(name = "uk_workspace_setup_run_workspace", columnNames = "workspace_id")
)
public class WorkspaceSetupRun {

    /** Room for the configured cap (256 KB by default) in characters. */
    static final int MAX_LOG_COLUMN_LENGTH = 1_048_576;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "workspace_setup_run_id")
    private Long workspaceSetupRunId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "workspace_id", nullable = false, length = 40)
    private String workspaceId;

    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    @Column(name = "definition_version", nullable = false)
    private int definitionVersion;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "run_state", nullable = false, length = 20)
    private WorkspaceSetupState runState;

    @Column(name = "command_count", nullable = false)
    private int commandCount;

    /** 1-based; null unless a command failed or timed out. */
    @Column(name = "failed_command_number")
    private Integer failedCommandNumber;

    @Column(name = "exit_code")
    private Integer exitCode;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "setup_log", length = MAX_LOG_COLUMN_LENGTH)
    private String setupLog;

    @Column(name = "log_truncated", nullable = false)
    private boolean logTruncated;

    /** Feature C2: 1 for the run after a confirmation; +1 for each "run setup again" of the same version. */
    @org.hibernate.annotations.ColumnDefault("1")
    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber = 1;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @org.hibernate.annotations.ColumnDefault("'CONFIRMATION'")
    @Column(name = "run_reason", nullable = false, length = 20)
    private WorkspaceSetupRunReason runReason = WorkspaceSetupRunReason.CONFIRMATION;

    /** Required by JPA. */
    protected WorkspaceSetupRun() {
    }

    public WorkspaceSetupRun(Long companyId, String workspaceId, Long sharedProjectId) {
        this.companyId = companyId;
        this.workspaceId = workspaceId;
        this.sharedProjectId = sharedProjectId;
    }

    public void start(int newDefinitionVersion, int newCommandCount, Instant now) {
        start(newDefinitionVersion, newCommandCount, now, 1, WorkspaceSetupRunReason.CONFIRMATION);
    }

    public void start(int newDefinitionVersion, int newCommandCount, Instant now, int newAttemptNumber,
                      WorkspaceSetupRunReason newRunReason) {
        this.attemptNumber = newAttemptNumber;
        this.runReason = newRunReason;
        this.definitionVersion = newDefinitionVersion;
        this.commandCount = newCommandCount;
        this.runState = WorkspaceSetupState.RUNNING;
        this.failedCommandNumber = null;
        this.exitCode = null;
        this.startedAt = now;
        this.finishedAt = null;
        this.setupLog = "";
        this.logTruncated = false;
    }

    public void finish(WorkspaceSetupState finalState, Integer newFailedCommandNumber, Integer newExitCode,
                       String newSetupLog, boolean newLogTruncated, Instant now) {
        this.runState = finalState;
        this.failedCommandNumber = newFailedCommandNumber;
        this.exitCode = newExitCode;
        this.setupLog = newSetupLog;
        this.logTruncated = newLogTruncated;
        this.finishedAt = now;
    }

    public Duration duration() {
        return Duration.between(startedAt, finishedAt == null ? Instant.now() : finishedAt);
    }

    public Long getCompanyId() { return companyId; }
    public Long getWorkspaceSetupRunId() { return workspaceSetupRunId; }
    public String getWorkspaceId() { return workspaceId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public int getDefinitionVersion() { return definitionVersion; }
    public WorkspaceSetupState getRunState() { return runState; }
    public int getCommandCount() { return commandCount; }
    public Integer getFailedCommandNumber() { return failedCommandNumber; }
    public Integer getExitCode() { return exitCode; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public String getSetupLog() { return setupLog; }
    public boolean isLogTruncated() { return logTruncated; }

    /** Never the log. */
    @Override
    public String toString() {
        return "WorkspaceSetupRun[" + workspaceId + ", v" + definitionVersion + ", " + runState + "]";
    }

    public int getAttemptNumber() { return attemptNumber; }
    public WorkspaceSetupRunReason getRunReason() { return runReason; }
}
