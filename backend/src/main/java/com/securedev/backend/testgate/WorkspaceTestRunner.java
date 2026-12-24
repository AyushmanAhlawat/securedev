package com.securedev.backend.testgate;

/**
 * Feature T: runs a confirmed test definition inside the workspace container, as "dev", in the background (its own
 * bounded pool): first that the folder and each command's program exist (a missing tool fails with a clear reason and
 * a toolchain proposal where SecureDev has one), then the commands one after another with one overall time limit,
 * a capped live log, and the I3 container limits. Audits TEST_RUN_PASSED / TEST_RUN_FAILED (never the commands).
 */
public interface WorkspaceTestRunner {

    /**
     * @return false if the pool is full (the run is then FAILED with NOT_STARTED)
     */
    boolean startInBackground(Long workspaceTestRunId, String workspaceContainerId, TestDefinition testDefinition);

    /** At start-up: runs left RUNNING by a stopped server become FAILED (RESTARTED). @return how many */
    int failInterruptedRuns();
}
