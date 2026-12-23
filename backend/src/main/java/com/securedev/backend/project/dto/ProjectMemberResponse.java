package com.securedev.backend.project.dto;

import com.securedev.backend.project.ProjectMemberRole;

import java.time.Instant;

/** One member as shown on the owner's "members" screen. */
public record ProjectMemberResponse(
        Long projectMemberId,
        Long userAccountId,
        String githubLogin,
        String displayName,
        ProjectMemberRole projectMemberRole,
        String sharedFolderPath,
        Instant createdAt
) {
}