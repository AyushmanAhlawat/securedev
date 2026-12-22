package com.securedev.backend.workspace;

/** Whose workspace it is and in which project (internal lookups, e.g. the package request log). */
public record WorkspaceOwnership(String workspaceId, Long sharedProjectId, Long userAccountId, String githubLogin) {
}
