package com.securedev.backend.project.dto;

import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.project.SharedProjectStatus;

/**
 * A project from the caller's point of view.
 *
 * @param mySharedFolderPath  null = whole project, otherwise the only folder the caller may see
 * @param sharedProjectStatus ACTIVE, or why GitHub access stopped (then project calls answer 409)
 */
public record SharedProjectResponse(
        Long sharedProjectId,
        String githubRepoFullName,
        String defaultBranchName,
        ProjectMemberRole myProjectMemberRole,
        String mySharedFolderPath,
        SharedProjectStatus sharedProjectStatus
) {
}