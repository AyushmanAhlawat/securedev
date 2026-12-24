package com.securedev.backend.testgate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Duration;
import java.time.Instant;

/**
 * Feature T: one test run in a workspace, on the commit that was HEAD when it started. Only a PASSED run that
 * started on a clean work tree, with the project's current definition, lets that commit leave SecureDev. The log is
 * size-capped and readable only by the workspace's user; never logged or audited.
 */
@Entity
@Table(name = "workspace_test_runs")
public class WorkspaceTestRun {

    /** Why a run failed before or around its commands (null: a command failed or timed out). */
    public enum FailureReason { MISSING_TOOL, MISSING_FOLDER, CONTAINER_STOPPED, RESTARTED, NOT_STARTED }

    static final int MAX_LOG_COLUMN_LENGTH = 1_048_576;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "workspace_test_run_id")
    private Long workspaceTestRunId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "workspace_id", nullable = false, length = 40, updatable = false)
    private String workspaceId;

    @Column(name = "shared_project_id", nullable = false, updatable = false)
    private Long sharedProjectId;

    @Column(name = "user_account_id", nullable = false, updatable = false)
    private Long userAccountId;

    @Column(name = "commit_sha", nullable = false, length = 40, updatable = false)
    private String commitSha;

    @Column(name = "clean_work_tree", nullable = false, updatable = false)
    private boolean cleanWorkTree;

    @Column(name = "definition_version", nullable = false, updatable = false)
    private int definitionVersion;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "run_state", nullable = false, length = 20)
    private TestRunState runState;

    @Column(name = "command_count", nullable = false, updatable = false)
    private int commandCount;

    /** 1-based; set when a command failed or timed out. */
    @Column(name = "failed_command_number")
    private Integer failedCommandNumber;

    @Column(name = "exit_code")
    private Integer exitCode;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "failure_reason", length = 30)
    private FailureReason failureReason;

    /** MISSING_TOOL: the command's program, e.g. "mvn". */
    @Column(name = "missing_tool", length = 40)
    private String missingTool;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "test_log", length = MAX_LOG_COLUMN_LENGTH)
    private String testLog;

    @Column(name = "log_truncated", nullable = false)
    private boolean logTruncated;

    protected WorkspaceTestRun() {
    }

    public WorkspaceTestRun(Long companyId, String workspaceId, Long sharedProjectId, Long userAccountId,
                            String commitSha, boolean cleanWorkTree, int definitionVersion, int commandCount,
                            Instant startedAt) {
        this.companyId = companyId;
        this.workspaceId = workspaceId;
        this.sharedProjectId = sharedProjectId;
        this.userAccountId = userAccountId;
        this.commitSha = commitSha;
        this.cleanWorkTree = cleanWorkTree;
        this.definitionVersion = definitionVersion;
        this.commandCount = commandCount;
        this.startedAt = startedAt;
        this.runState = TestRunState.RUNNING;
        this.testLog = "";
    }

    /** While RUNNING: the log so far (the Tests tab follows it). */
    public void updateLog(String testLog, boolean logTruncated) {
        this.testLog = testLog;
        this.logTruncated = logTruncated;
    }

    public void finish(TestRunState finalState, Integer failedCommandNumber, Integer exitCode, FailureReason failureReason,
                       String missingTool, String testLog, boolean logTruncated, Instant finishedAt) {
        this.runState = finalState;
        this.failedCommandNumber = failedCommandNumber;
        this.exitCode = exitCode;
        this.failureReason = failureReason;
        this.missingTool = missingTool;
        this.testLog = testLog;
        this.logTruncated = logTruncated;
        this.finishedAt = finishedAt;
    }

    public Duration duration() {
        return Duration.between(startedAt, finishedAt == null ? Instant.now() : finishedAt);
    }

    public Long getWorkspaceTestRunId() { return workspaceTestRunId; }
    public Long getCompanyId() { return companyId; }
    public String getWorkspaceId() { return workspaceId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public Long getUserAccountId() { return userAccountId; }
    public String getCommitSha() { return commitSha; }
    public boolean isCleanWorkTree() { return cleanWorkTree; }
    public int getDefinitionVersion() { return definitionVersion; }
    public TestRunState getRunState() { return runState; }
    public int getCommandCount() { return commandCount; }
    public Integer getFailedCommandNumber() { return failedCommandNumber; }
    public Integer getExitCode() { return exitCode; }
    public FailureReason getFailureReason() { return failureReason; }
    public String getMissingTool() { return missingTool; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public String getTestLog() { return testLog; }
    public boolean isLogTruncated() { return logTruncated; }
}
