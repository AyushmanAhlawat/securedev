package com.securedev.backend.workspace;

/** Published after a workspace row was deleted and committed (e.g. the terminal module removes its container). */
public record WorkspaceDeletedEvent(String workspaceId, Long sharedProjectId) {
}
