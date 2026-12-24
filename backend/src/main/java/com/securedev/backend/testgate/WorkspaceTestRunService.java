package com.securedev.backend.testgate;

import com.securedev.backend.testgate.dto.TestRunResponse;
import com.securedev.backend.testgate.dto.WorkspaceTestRunsResponse;

import java.util.Optional;

/**
 * Feature T: test runs of the caller's own workspace (others 404). Starting needs project.code.write (403), a confirmed
 * definition (409), no run going on (409) and the cooldown (429: one per 10 s, 60 per hour); the run records HEAD and
 * whether the work tree was clean.
 */
public interface WorkspaceTestRunService {

    /** 202: started in the background; follow it with {@link #getTestRun}. */
    TestRunResponse startTestRun(Long actingUserAccountId, String workspaceId);

    /** The gate for the current commit and the latest runs (no logs). */
    WorkspaceTestRunsResponse listTestRuns(Long actingUserAccountId, String workspaceId);

    /** One run with its (capped) log. */
    TestRunResponse getTestRun(Long actingUserAccountId, String workspaceId, Long workspaceTestRunId);

    /** Home (internal, no access check): the state of this workspace's newest run. */
    Optional<TestRunState> latestRunState(String workspaceId);
}
