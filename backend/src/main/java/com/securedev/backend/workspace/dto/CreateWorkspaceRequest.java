package com.securedev.backend.workspace.dto;

/** Body of POST /api/v1/workspaces */
public record CreateWorkspaceRequest(
        Long sharedProjectId
) {
}