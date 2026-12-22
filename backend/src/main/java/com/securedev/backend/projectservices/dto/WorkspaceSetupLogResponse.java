package com.securedev.backend.projectservices.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * GET /api/v1/workspaces/{id}/setup-log (the workspace's user and the project owner only; never cached).
 *
 * @param state      RUNNING, SUCCEEDED, FAILED, TIMED_OUT, or NONE (no setup ran yet / nothing to run)
 * @param log        the commands' output, size-capped; "setup command N of M" headers instead of command text
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkspaceSetupLogResponse(
        String workspaceId,
        Integer definitionVersion,
        String state,
        Integer commandCount,
        Integer failedCommandNumber,
        Integer exitCode,
        Instant startedAt,
        Instant finishedAt,
        Long durationSeconds,
        String log,
        Boolean logTruncated,
        Integer attemptNumber,
        String runReason
) {
}
