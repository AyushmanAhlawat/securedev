package com.securedev.backend.project;

/** Plain values for other modules (e.g. webhooks): which ACTIVE project a GitHub repo belongs to. */
public record GithubLinkedProject(
        Long companyId,
        Long sharedProjectId,
        String githubRepoFullName,
        String githubRepoName,
        Long githubAppInstallationId,
        String defaultBranchName
) {
}
