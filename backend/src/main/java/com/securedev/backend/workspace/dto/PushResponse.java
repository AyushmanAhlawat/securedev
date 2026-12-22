package com.securedev.backend.workspace.dto;

/** The branch and commit that are now on GitHub. */
public record PushResponse(
        String branchName,
        String commitSha
) {
}
