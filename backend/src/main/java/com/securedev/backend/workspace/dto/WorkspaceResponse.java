package com.securedev.backend.workspace.dto;

import com.securedev.backend.workspace.Workspace;

/** Workspace as shown to the browser. No server path is ever included. */
public record WorkspaceResponse(
        String workspaceId,
        Long sharedProjectId,
        String githubRepoFullName,
        String status
) {
    public static WorkspaceResponse from(Workspace workspace) {
        return new WorkspaceResponse(
                workspace.getWorkspaceId(),
                workspace.getSharedProject().getSharedProjectId(),
                workspace.getSharedProject().getGithubRepoFullName(),
                workspace.getStatus().name());
    }
}