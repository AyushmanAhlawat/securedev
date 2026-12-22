package com.securedev.backend.workspace;

/** Repo facts a workspace's git actions need, loaded in one query (no lazy loading). */
public record WorkspaceProjectCoordinates(
        String workspaceId,
        Long sharedProjectId,
        String githubRepoOwner,
        String githubRepoName,
        String defaultBranchName,
        Long githubAppInstallationId
) {
    /** "owner/repo" */
    public String githubRepoFullName() {
        return githubRepoOwner + "/" + githubRepoName;
    }
}
