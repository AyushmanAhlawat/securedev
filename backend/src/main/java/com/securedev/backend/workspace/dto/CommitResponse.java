package com.securedev.backend.workspace.dto;

/** The new commit on the workspace's current branch. */
public record CommitResponse(
        String commitSha,
        String branchName
) {
}
