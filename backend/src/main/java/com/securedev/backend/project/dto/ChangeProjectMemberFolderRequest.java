package com.securedev.backend.project.dto;

/** Body of PUT /api/v1/projects/{sharedProjectId}/members/{projectMemberId}: null/blank = whole project. */
public record ChangeProjectMemberFolderRequest(String sharedFolderPath) {
}
