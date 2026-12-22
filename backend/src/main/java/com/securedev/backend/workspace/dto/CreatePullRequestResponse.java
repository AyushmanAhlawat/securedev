package com.securedev.backend.workspace.dto;

/** The pull request opened on GitHub (reviewed and merged there by the owner). */
public record CreatePullRequestResponse(
        Integer pullRequestNumber,
        String pullRequestUrl,
        String headBranchName,
        String baseBranchName
) {
}
