package com.securedev.backend.project;

/** Published when a project is connected or reconnected; listeners run after the commit. Never a token. */
public record SharedProjectConnectedEvent(
        Long sharedProjectId,
        String githubRepoFullName,
        String githubRepoName,
        Long githubAppInstallationId,
        String defaultBranchName
) {
}
