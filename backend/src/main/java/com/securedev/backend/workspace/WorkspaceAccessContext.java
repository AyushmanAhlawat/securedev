package com.securedev.backend.workspace;

import com.securedev.backend.project.ProjectAccessGrant;

import java.nio.file.Path;

/**
 * Result of a successful workspace access check.
 *
 * @param workspaceDirectoryPath real server folder (internal, never sent to the browser)
 * @param projectAccessGrant     the caller's role + shared folder in this project
 */
public record WorkspaceAccessContext(
        String workspaceId,
        Path workspaceDirectoryPath,
        ProjectAccessGrant projectAccessGrant
) {
}