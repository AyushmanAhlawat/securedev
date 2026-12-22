package com.securedev.backend.project.dto;

/**
 * Body of POST /api/v1/projects
 *
 * @param githubRepoOwner   GitHub org/user, e.g. "acme"
 * @param githubRepoName    repo name, e.g. "payments-service"
 * @param defaultBranchName optional; "main" if blank
 */
public record ConnectSharedProjectRequest(
        String githubRepoOwner,
        String githubRepoName,
        String defaultBranchName
) {
}