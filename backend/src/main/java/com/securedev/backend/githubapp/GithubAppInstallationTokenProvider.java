package com.securedev.backend.githubapp;

/** Gives a valid installation token for one repo, reusing it until it nearly expires. */
public interface GithubAppInstallationTokenProvider {

    /** Never log, store or return the result to a browser. */
    String getRepositoryAccessToken(Long installationId, String repositoryName);

    /**
     * A token that may only open pull requests (pull_requests:write), cached separately.
     * Use ONLY for GithubAppClient.createPullRequest. Never log, store or return it.
     */
    String getPullRequestAccessToken(Long installationId, String repositoryName);
}