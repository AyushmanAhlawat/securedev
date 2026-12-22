package com.securedev.backend.workspace;

/**
 * Published when a workspace was saved as CREATING; handled after the DB commit by a background worker.
 * Ids only: never tokens or paths.
 */
public record WorkspacePreparationRequestedEvent(
        String workspaceId,
        Long sharedProjectId,
        Long actingUserAccountId
) {
}
