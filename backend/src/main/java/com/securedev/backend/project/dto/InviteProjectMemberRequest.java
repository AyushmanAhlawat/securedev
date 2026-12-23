package com.securedev.backend.project.dto;

/**
 * Body of POST /api/v1/projects/{sharedProjectId}/members: one teammate, by SecureDev account (Feature O3) or by
 * GitHub login.
 *
 * @param userAccountId    a member of the company (preferred)
 * @param githubLogin      or their GitHub username
 * @param sharedFolderPath null/blank = whole project, or a folder like "src/payments"
 */
public record InviteProjectMemberRequest(
        Long userAccountId,
        String githubLogin,
        String sharedFolderPath
) {
}
