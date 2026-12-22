package com.securedev.backend.project.dto;

/**
 * Body of POST /api/v1/projects/{sharedProjectId}/members
 *
 * @param githubLogin      GitHub username of the person to invite
 * @param sharedFolderPath null/blank = whole project, or a folder like "src/payments"
 */
public record InviteProjectMemberRequest(
        String githubLogin,
        String sharedFolderPath
) {
}