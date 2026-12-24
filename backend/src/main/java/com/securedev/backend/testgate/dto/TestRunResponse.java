package com.securedev.backend.testgate.dto;

import java.time.Instant;

/**
 * Feature T: one test run. {@code log} only when one run is read (GET …/test-runs/{runId}); never the commands.
 *
 * @param failureReason MISSING_TOOL, MISSING_FOLDER, CONTAINER_STOPPED, RESTARTED or NOT_STARTED; null when a
 *                      command failed or timed out, or the run passed
 */
public record TestRunResponse(Long runId, String commitSha, boolean cleanWorkTree, String status,
                              int commandCount, Integer failedCommandNumber, Integer exitCode, String failureReason,
                              String missingTool, Instant startedAt, Instant finishedAt, long durationSeconds,
                              String log, boolean logTruncated) {
}
