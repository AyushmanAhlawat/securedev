package com.securedev.backend.workspace.dto;

/**
 * Result of POST /api/v1/workspaces/{id}/update-from-default-branch.
 *
 * @param outcome    MERGED, FAST_FORWARDED or UP_TO_DATE (a conflict is a 409, never a 200)
 * @param newHeadSha the workspace's commit after the update
 */
public record WorkspaceUpdateResponse(
        String outcome,
        String newHeadSha
) {
}
