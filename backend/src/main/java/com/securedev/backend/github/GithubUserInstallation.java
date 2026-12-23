package com.securedev.backend.github;

/**
 * Feature O4: one installation of the SecureDev App that a GitHub user can access (GET /user/installations).
 *
 * @param accountType         "User" or "Organization" (anything else, e.g. an enterprise, is not linkable)
 * @param repositorySelection "all" or "selected"
 */
public record GithubUserInstallation(Long installationId, Long accountId, String accountLogin, String accountType,
                                     String repositorySelection) {
}
