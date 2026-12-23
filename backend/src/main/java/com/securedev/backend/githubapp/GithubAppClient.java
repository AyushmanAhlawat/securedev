package com.securedev.backend.githubapp;

import com.securedev.backend.githubapp.dto.GithubAppInstallationToken;
import com.securedev.backend.githubapp.dto.GithubPullRequestResponse;

import java.util.Optional;

/** All GitHub REST calls made AS the SecureDev GitHub App. */
public interface GithubAppClient {

    /** Empty if the app is not installed on owner/repo. */
    Optional<Long> findRepositoryInstallationId(String repositoryOwner, String repositoryName);

    /**
     * Feature O4: every repository the App may access in this installation (names and default branches), read with a
     * short token limited to metadata:read. At most 1,000.
     */
    java.util.List<com.securedev.backend.githubapp.dto.GithubAccessibleRepository> listInstallationRepositories(
            Long installationId);

    /** A 1-hour token limited to this one repository. */
    GithubAppInstallationToken createRepositoryInstallationToken(Long installationId, String repositoryName);

    /** A 1-hour token for this one repository that may ONLY open pull requests (pull_requests:write). */
    GithubAppInstallationToken createPullRequestInstallationToken(Long installationId, String repositoryName);

    /** The user's permission on the repo: admin, write, read or none. */
    String getUserRepositoryPermission(String repositoryOwner, String repositoryName,
                                       String githubLogin, String installationAccessToken);

    /**
     * Opens a pull request head → base in the same repository. Never merges, approves or closes.
     *
     * @param pullRequestAccessToken a token from createPullRequestInstallationToken
     * @throws org.springframework.web.client.HttpClientErrorException e.g. 422 if a PR already exists
     */
    GithubPullRequestResponse createPullRequest(String repositoryOwner, String repositoryName,
                                                String headBranchName, String baseBranchName,
                                                String pullRequestTitle, String pullRequestBody,
                                                String pullRequestAccessToken);

    /**
     * The repository's default branch as GitHub reports it (e.g. "main"), read with an installation token.
     *
     * @return the name, or null if GitHub sent none
     */
    String getRepositoryDefaultBranch(String repositoryOwner, String repositoryName, String installationAccessToken);
}
